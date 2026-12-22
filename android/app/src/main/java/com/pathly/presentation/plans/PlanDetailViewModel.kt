package com.pathly.presentation.plans

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.di.ComputeDispatcher
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlanActuals
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.sameContentAs
import com.pathly.domain.query.withDayRemoved
import com.pathly.domain.query.withItemMovedToDay
import com.pathly.domain.query.withItemRemoved
import com.pathly.domain.query.withItemUpdated
import com.pathly.domain.query.withMemoAdded
import com.pathly.domain.query.withNote
import com.pathly.domain.query.withOrder
import com.pathly.domain.query.withPlacesAdded
import com.pathly.domain.query.withTitle
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.newUuid
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.util.Logger
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Date
import javax.inject.Inject
import kotlin.uuid.Uuid

/** 計画の詳細の読み込みの状態。 */
sealed interface PlanDetailState {
  data object Loading : PlanDetailState

  /** 計画も下書きも無い（消した）。 */
  data object Missing : PlanDetailState

  data class Loaded(val edit: PlanEditState) : PlanDetailState
}

/** 計画の詳細から出す一言（スナックバー）や、画面を離れる合図。 */
sealed interface PlanDetailEvent {
  data class Failed(val message: String) : PlanDetailEvent

  data class Message(val message: String) : PlanDetailEvent

  /** 新しく登録した場所を [day] 日目に足した（シートをその日へ寄せる）。 */
  data class PlaceAdded(val day: Int) : PlanDetailEvent

  /** 計画を消した（一覧に戻って取り消しを出す。[undoToken] で取り消す）。 */
  data class Deleted(val title: String, val undoToken: UndoToken) : PlanDetailEvent

  /** 戻るときに変えた中身を下書きに残した（戻った先で［変更を捨てる］を出す。[draftId] を [before] に戻し、null なら下書きを消す）。 */
  data class DraftKept(val title: String, val draftId: Uuid, val before: PlanEditSnapshot?) : PlanDetailEvent

  /** 画面を離れる（変えていない・一度も保存していない計画の下書きを捨てた）。 */
  data object Leave : PlanDetailEvent
}

/**
 * 計画の詳細（→ docs/specs/plans.md の「計画の詳細」）。
 *
 * ViewModel が持つのは、編集中の中身（[state]）の読み込み・編集・一つ戻す・保存と下書き・削除だけ。編集の決まりは
 * [PlanEditState] の関数が持ち、ここは受けた操作を渡して返った状態を入れる。ほかのまとまりは部品のホルダーに分け、
 * それぞれが自分の状態を持つ（→ docs/designs/architecture.md の「画面の中のまとまりはホルダーに分ける」）:
 * 計画と実績（[actuals]）・計画の状態（[status]）・変更の履歴（[history]）・場所を足す（[placeAdding]）。
 */
@HiltViewModel
class PlanDetailViewModel @Inject constructor(
  private val planQueries: PlanQueries,
  private val planEdit: PlanEditUseCase,
  private val savedStateHandle: SavedStateHandle,
  placeEditUseCase: PlaceEditUseCase,
  placeQueries: PlaceQueries,
  placeSearch: PlaceSearch,
  trackQueries: TrackQueries,
  stopQueries: StopQueries,
  recordingQueries: RecordingQueries,
  @ComputeDispatcher computeDispatcher: CoroutineDispatcher,
  // 保存した後に「完了にしますか？」の条件に当たっていれば聞く（→ docs/specs/plans.md の「完了にするか聞く」）。
  completion: PlanCompletionUseCase,
) : ViewModel() {

  private val logger = Logger("PlanDetailViewModel")

  // 画面の移動の引数は id の文字列（新しい計画は Uuid.NIL → PlanView.isSaved）。
  private val planIdArg: Uuid get() = savedStateHandle.get<String>(ARG_PLAN_ID)?.let(Uuid::parseOrNull) ?: Uuid.NIL
  private val draftIdArg: Uuid? get() = savedStateHandle.get<String>(ARG_DRAFT_ID)?.let(Uuid::parseOrNull)

  private val _state = MutableStateFlow<PlanDetailState>(PlanDetailState.Loading)

  val state: StateFlow<PlanDetailState> = _state.asStateFlow()

  /** 場所の名前とアンカーの座標（足した場所を名前・地図に出すのに使う）。 */
  val places: StateFlow<Map<Uuid, PlanPlace>> = planQueries.observePlanPlaces()
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

  /** 選んでいる日（null は「すべて」）。 */
  val selectedDay: StateFlow<Int?> = savedStateHandle.getStateFlow<Int?>(KEY_SELECTED_DAY, null)

  private val _events = MutableSharedFlow<PlanDetailEvent>(extraBufferCapacity = 4)
  val events: SharedFlow<PlanDetailEvent> = _events.asSharedFlow()

  private val edit: PlanEditState? get() = (_state.value as? PlanDetailState.Loaded)?.edit

  // 足した行に振る id（保存してもそのまま使う → adr/0077）。
  private fun newItemId(): Uuid = newUuid()

  private fun reportFailure(message: String) {
    _events.tryEmit(PlanDetailEvent.Failed(message))
  }

  /**
   * 計画と実績: 結び付いた経路・行った場所・記録中の経路・重ねる線（→ docs/specs/plans.md の「計画と実績」）。
   * 結び付きは保存済みの計画のものに、保存までの予定（外す・結び付ける）を重ねる。
   */
  internal val actuals = PlanDetailActuals(
    savedPlanId = _state.map { (it as? PlanDetailState.Loaded)?.edit?.saved?.plan?.id ?: Uuid.NIL },
    pendingLinks = _state.map { s -> (s as? PlanDetailState.Loaded)?.edit?.let { PendingLinks(it.linkTrackIds, it.unlinkTrackIds) } ?: PendingLinks() },
    planQueries = planQueries,
    trackQueries = trackQueries,
    stopQueries = stopQueries,
    recordingQueries = recordingQueries,
    scope = viewModelScope,
    computeDispatcher = { computeDispatcher },
  )

  /** 計画の状態・完了の帯・「完了にしますか？」・日付の重なり（→ docs/specs/plans.md の「計画の状態」）。 */
  internal val status = PlanStatusActions(viewModelScope, planQueries, planEdit, completion, state, ::reportFailure)

  /** 変更の履歴・この版から編集する（→ docs/specs/plans.md の「変更の履歴」）。 */
  internal val history = PlanHistoryActions(
    scope = viewModelScope,
    planQueries = planQueries,
    planId = { planIdArg },
    state = state,
    places = places,
    newItemId = ::newItemId,
    tracksOutside = ::tracksOutside,
    applyVersion = { loaded -> updateEdit { it.contentChanged { loaded } } },
  )

  /** 地図・検索から場所を登録して日に足す・地図の上の検索窓（→ docs/specs/plans.md の「場所を足す」）。 */
  internal val placeAdding = PlanPlaceAdding(
    scope = viewModelScope,
    placeEditUseCase = placeEditUseCase,
    placeQueries = placeQueries,
    placeSearch = placeSearch,
    places = places,
    currentPlan = { edit?.detail?.plan },
    addToDay = { day, place -> change { it.withPlacesAdded(day, listOf(place)) { newItemId() } } },
    emit = { _events.tryEmit(it) },
  )

  /** 書き込みの順番と、画面が見えなくなったときの下書き（→ docs/specs/plans.md の「保存と下書き」）。 */
  private val drafts = PlanDraftKeeping(
    scope = viewModelScope,
    logger = logger,
    edit = { edit },
    write = { e ->
      // 新しい計画の下書きの id は書く前に控える（隠れた直後に端末が画面の状態を控えるので、書き終えてからでは間に合わず、
      // 裏で落とされて戻ったときに空の計画が開いてしまう）。
      if (e.isNew && e.draftId == null) savedStateHandle[ARG_DRAFT_ID] = newUuid().toString()
      try {
        val draftId = planEdit.saveDraft(e.draftId ?: draftIdArg, e.detail, e.unlinkTrackIds, e.linkTrackIds)
        savedStateHandle[ARG_DRAFT_ID] = draftId.toString()
        setEdit { it.draftWritten(e.snapshot, draftId, Date()) }
      } catch (failure: Exception) {
        savedStateHandle[ARG_DRAFT_ID] = e.draftId?.toString()
        throw failure
      }
    },
    remove = { e ->
      e.draftId?.let { planEdit.deleteDraft(it) }
      savedStateHandle[ARG_DRAFT_ID] = null
      setEdit { it.draftRemoved() }
    },
    onHiddenWriteFailed = { _returnMessage.value = HIDDEN_DRAFT_FAILED },
  )

  init {
    load()
    keepPlacesFresh()
    keepInStepWithSaved()
  }

  /**
   * 行が持つ場所の名前・座標を、場所の一覧の今の値に合わせる（場所の名前は場所のもの → docs/specs/plans.md）。
   * 施設を登録すると、名前は Google から引いた後で入るので、足した直後の行は名前が無く緯度経度で出てしまう。
   * 場所が消えたら、それを指す保存していない行を外す（→ docs/specs/plans.md の「計画で使っている場所」）。
   */
  private fun keepPlacesFresh() {
    viewModelScope.launch {
      var previous = emptySet<Uuid>()
      places.collect { known ->
        val gone = previous - known.keys
        previous = known.keys
        applyOutsideChange { it.withPlacesGone(gone).withFreshPlaces(known) }
      }
    }
  }

  /**
   * 保存済みの計画がほかの画面で変わったら（場所を消した・まとめた・その取り消し）、編集中の中身に合わせる
   * （→ docs/specs/plans.md の「計画で使っている場所」）。新しい計画は保存してから見張る。
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  private fun keepInStepWithSaved() {
    viewModelScope.launch {
      _state.map { (it as? PlanDetailState.Loaded)?.edit?.saved?.plan?.id }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) emptyFlow() else planQueries.observePlanDetail(id) }
        .collect { after -> if (after != null) applyOutsideChange { it.withSavedChanged(after) } }
    }
  }

  /**
   * ほかの画面での変化を編集中の状態に当てる（操作には数えない）。手を付けている（保存していない変更・下書き・新しい計画）ときに
   * 中身が変わったら、黙って行が消えたように見えないよう一言出す。変わるのはほかの画面にいる間なので、[events] ではなく
   * 戻ったときに出す一言（[returnMessage]）にする（画面が裏にある間は [events] を受ける人がいない）。
   */
  private fun applyOutsideChange(transform: (PlanEditState) -> PlanEditState) {
    val before = edit ?: return
    updateEdit(transform)
    val after = edit ?: return
    if ((before.hasEditsToReplace || before.isNew) && !after.detail.sameContentAs(before.detail)) {
      _returnMessage.value = OUTSIDE_CHANGE_MESSAGE
    }
  }

  private val _returnMessage = MutableStateFlow<String?>(null)

  /**
   * 詳細の画面に戻ったときに出す一言（ほかの画面で場所を消した・まとめたので行を合わせた・隠れたときに下書きに残せなかった）。
   * 出したら [consumeReturnMessage]。
   */
  val returnMessage: StateFlow<String?> = _returnMessage.asStateFlow()

  fun consumeReturnMessage() {
    _returnMessage.value = null
  }

  private fun load() {
    viewModelScope.launch {
      val saved = if (planIdArg != Uuid.NIL) planQueries.loadPlan(planIdArg) else null
      val draft = if (planIdArg != Uuid.NIL || draftIdArg != null) planQueries.loadDraft(planIdArg, draftIdArg) else null
      _state.value = when {
        draft != null -> PlanDetailState.Loaded(PlanEditState.ofDraft(draft, saved))
        saved != null -> PlanDetailState.Loaded(PlanEditState.ofSaved(saved))
        planIdArg == Uuid.NIL && draftIdArg == null -> PlanDetailState.Loaded(PlanEditState.ofNew(NEW_PLAN_TITLE))
        else -> PlanDetailState.Missing
      }
    }
  }

  /** 編集中の状態を [transform] の結果にする（読み込み中・消した後は何もしない）。 */
  private fun setEdit(transform: (PlanEditState) -> PlanEditState) {
    _state.update { s -> if (s is PlanDetailState.Loaded) s.copy(edit = transform(s.edit)) else s }
  }

  /** 操作で編集中の状態を変える。選んでいた日が無くなったら「すべて」に戻す。 */
  private fun updateEdit(transform: (PlanEditState) -> PlanEditState) {
    setEdit(transform)
    val e = edit ?: return
    val day = selectedDay.value
    if (day != null && e.dayStillThere(day) == null) selectDay(null)
  }

  /** 計画の中身を変える（1 回が一つ戻すの 1 つ → docs/specs/plans.md の「一つ戻す・進める」）。 */
  private fun change(transform: (PlanDetail) -> PlanDetail) = updateEdit { it.contentChanged(transform) }

  /** 一つ戻す。控えの場所の名前・座標は古いことがあるので、場所の一覧の今の値に合わせる（名前の取り直しは操作に数えない）。 */
  fun undo() = updateEdit { it.undone().withFreshPlaces(places.value) }

  /** 一つ進める。 */
  fun redo() = updateEdit { it.redone().withFreshPlaces(places.value) }

  fun selectDay(day: Int?) {
    savedStateHandle[KEY_SELECTED_DAY] = day
  }

  /** 名前を変える（見出しのダイアログ 1 回で 1 つの操作）。空なら「新しい計画」のまま。 */
  fun updateTitle(title: String) = change { it.withTitle(title.trim().ifEmpty { NEW_PLAN_TITLE }) }

  /** 計画のメモを変える（シートのメモのダイアログ 1 回で 1 つの操作）。空なら消す。 */
  fun updateNote(note: String?) = change { it.withNote(note?.trim()) }

  /** [startDate] と [dayCount] にしたとき、日付の外になる結び付いた経路（今結び付いて見えているもの。日付なしなら無い）。 */
  fun tracksOutside(startDate: LocalDate?, dayCount: Int): List<TrackView> {
    val plan = edit?.detail?.plan ?: return emptyList()
    val range = PlanActuals.rangeMillis(plan.copy(startDate = startDate, dayCount = dayCount)) ?: return emptyList()
    return actuals.state.value.linked.map { it.track }.filter { it.startTime.time !in range }
  }

  /** 日付と日数を変える。[unlinkOutside] なら、日付の外になる結び付いた経路を外す予定にする（1 つの操作）。 */
  fun setDates(startDate: LocalDate?, dayCount: Int, unlinkOutside: Boolean = false) {
    val outside = if (unlinkOutside) tracksOutside(startDate, dayCount).map { it.id } else emptyList()
    updateEdit { it.withDates(startDate, dayCount, outside) }
  }

  fun addPlaces(day: Int, placeIds: List<Uuid>) {
    val known = places.value
    val added = placeIds.mapNotNull { known[it] }
    change { it.withPlacesAdded(day, added) { newItemId() } }
  }

  fun addMemo(day: Int, title: String, plannedTime: Int?, note: String?) = change { it.withMemoAdded(day, title.trim(), plannedTime, note?.trim(), newItemId()) }

  fun updateItem(itemId: Uuid, title: String?, plannedTime: Int?, stayMinutes: Int?, note: String?) = change { it.withItemUpdated(itemId, title?.trim(), plannedTime, stayMinutes, note?.trim()) }

  fun moveItemToDay(itemId: Uuid, day: Int) = change { it.withItemMovedToDay(itemId, day) }

  /** 並べ替えた結果（上から順の行の id と、その行が入った日）。 */
  fun reorder(order: List<Pair<Uuid, Int>>) = change { it.withOrder(order) }

  /** 行を外す（取り消しのスナックバーは出さない。戻すのは一つ戻す → docs/designs/ui-direction.md の「操作の確定のしかた」の②）。 */
  fun removeItem(itemId: Uuid) = change { it.withItemRemoved(itemId) }

  /** [day] 日目を消す（行は前の日の末尾へ）。その日か後の日を選んでいたら「すべて」に戻す。 */
  fun removeDay(day: Int) {
    change { it.withDayRemoved(day) }
    val selected = selectedDay.value
    if (selected != null && selected >= day) selectDay(null)
  }

  /**
   * 経路を手で結び付ける・外す（「保存」まで入らない。1 回が一つ戻すの 1 つ → docs/specs/plans.md の「計画と実績」）。
   * 外す予定の経路を結び付け直す・結び付ける予定の経路を外すのは、予定を打ち消すだけ（結び付き方も変えない）。
   */
  fun setTrackLinked(trackId: Uuid, linked: Boolean) {
    // 今の見た目と同じなら何もしない（もう結び付いている経路を結び付け直して、結び付き方を手に変えないように）。
    if ((trackId in actuals.state.value.linkedTrackIds) == linked) return
    updateEdit { it.withTrackLinked(trackId, linked) }
  }

  /** 保存する。画面には残り「保存しました」を出す（→ docs/specs/plans.md の「保存と下書き」）。 */
  fun save() {
    // 書いている間にもう一度押しても、二度は書かない（新しい計画が 2 つできないように）。
    val e = edit ?: return
    if (e.isSaving) return
    // 下書きの間にほかの計画が同じ日に保存されていることがあるので、保存の前にも日付の重なりを見る。
    val plan = e.detail.plan
    status.overlappingPlan(plan.startDate, plan.dayCount)?.let { other ->
      reportFailure("日付が「${other.title}」と重なるので保存できません。日付と日数を変えてください")
      return
    }
    setEdit { it.withSaving(true) }
    viewModelScope.launch {
      try {
        // 保存の前の完了の条件（保存の後と比べて、新しく当たったものがあれば聞く → docs/specs/plans.md の「完了にするか聞く」）。
        val today = LocalDate.now()
        val before = status.checkBeforeSave(e.saved?.plan?.id ?: Uuid.NIL, today)
        // 結び付ける・外す予定も、保存と一緒に入れる（状態は入れた後で一度だけ求め直す）。
        // 隠れたときの下書きを書いている途中なら、書き終えてから、その下書きの番号で保存する（保存の後に下書きが残らないように）。
        val planId = drafts.inTurn { planEdit.savePlan(e.detail, edit?.draftId ?: e.draftId, e.unlinkTrackIds, e.linkTrackIds) }
        // 新しい計画を保存したら、この画面はその計画を指す（アプリが裏で落とされて戻ったときに、保存した計画を開くように）。
        savedStateHandle[ARG_PLAN_ID] = planId.toString()
        savedStateHandle[ARG_DRAFT_ID] = null
        val saved = planQueries.loadPlan(planId) ?: return@launch
        // 保存した中身で作り直す（書いている間は編集を受け付けていないので、捨てる編集は無い）。
        _state.value = PlanDetailState.Loaded(PlanEditState.ofSaved(saved))
        _events.tryEmit(PlanDetailEvent.Message("保存しました"))
        status.askAfterSave(planId, before, today)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Plan operation failed: 保存できませんでした", e)
        reportFailure("保存できませんでした")
      } finally {
        // 書けなかったら下書きを残したまま、編集に戻す（書けたら作り直した状態は保存中でない）。
        setEdit { it.withSaving(false) }
        drafts.saveEnded()
      }
    }
  }

  /** 下書きに残す。画面は閉じずに編集を続ける。 */
  fun saveDraft() {
    // 保存を書いている間は下書きに書かない（保存と入れ違いになる）。
    if (edit?.isSaving != false) return
    io("下書きに残せませんでした") {
      if (drafts.writeDraft(quiet = false) { true }) _events.tryEmit(PlanDetailEvent.Message("下書きに残しました"))
    }
  }

  /** 画面が見えなくなった（タブで移る・アプリを裏に回す・ほかの画面を開く）。変えた中身を黙って下書きに残す。 */
  fun keepDraftWhenHidden() = drafts.hidden()

  /** 画面がまた見えた（離れる合図が届かずに残っていれば、編集を続けられるようにする）。 */
  fun shown() = drafts.shown()

  /**
   * 戻る（→ docs/specs/plans.md の「保存と下書き」）。最後に書いた中身から変えていれば、聞かずに下書きに残してから離れ、
   * 戻った先で「変更を下書きに残しました［変更を捨てる］」を出す（[PlanDetailEvent.DraftKept]）。隠れたときにもう聞かずに残していれば、書かずに同じく出す。
   * 変えていなければそのまま離れる。
   * 保存中は受け流す。残せなかったら離れずに「下書きに残せませんでした」を出す（変更は画面に残る）。
   */
  fun back() {
    val e = edit ?: return
    if (e.isSaving || drafts.leaving) return
    io("下書きに残せませんでした") {
      drafts.writeDraft(quiet = true) { it.hasUnsavedChanges }
      val after = edit ?: return@io
      // 続けて押した戻るは、先の戻るで離れているので何もしない。保存中・残す間に変えたときは離れない。
      if (drafts.leaving || after.isSaving || after.hasUnsavedChanges) return@io
      drafts.leave()
      val draftId = after.draftId
      _events.tryEmit(if (drafts.keptQuietly && draftId != null) PlanDetailEvent.DraftKept(after.detail.plan.title, draftId, drafts.beforeQuiet) else PlanDetailEvent.Leave)
    }
  }

  /** 下書きを捨てて、保存済みの中身に戻す（一度も保存していなければ画面を離れる）。 */
  fun discardDraft() {
    if (edit?.isSaving != false) return
    io("下書きを捨てられませんでした") {
      // 隠れたときの下書きを書いている途中なら、書き終えてから捨てる（捨てた後に下書きが書かれないように）。
      drafts.inTurn {
        val e = edit ?: return@inTurn
        e.draftId?.let { planEdit.deleteDraft(it) }
        val restored = e.discarded()
        if (restored == null) {
          drafts.leave()
          _events.tryEmit(PlanDetailEvent.Leave)
        } else {
          _state.value = PlanDetailState.Loaded(restored)
          _events.tryEmit(PlanDetailEvent.Message("下書きを捨てました"))
        }
      }
    }
  }

  /** 計画を消す（保存済みのとき）。 */
  fun deletePlan() {
    val e = edit ?: return
    val saved = e.saved ?: return
    io("削除できませんでした") {
      // 隠れたときの下書きと入れ違いにならないように（消した計画の下書きが後から書かれないように）。
      val undoToken = drafts.inTurn { planEdit.deletePlan(saved.plan.id)?.also { drafts.leave() } } ?: return@io
      _events.tryEmit(PlanDetailEvent.Deleted(e.detail.plan.title, undoToken))
    }
  }

  private fun io(failure: String, block: suspend () -> Unit) = viewModelScope.launchPlanOperation(logger, failure, ::reportFailure, block)

  companion object {
    const val ARG_PLAN_ID = "planId"
    const val ARG_DRAFT_ID = "draftId"
    private const val KEY_SELECTED_DAY = "selectedDay"

    /** ほかの画面で場所を消した・まとめたので、編集中の行を合わせた（→ docs/specs/plans.md の「計画で使っている場所」）。 */
    internal const val OUTSIDE_CHANGE_MESSAGE = "ほかの画面で場所を消した・まとめたので、計画の行を合わせました"

    /** 画面が隠れたときに下書きに残せなかった（戻ったときに出す）。 */
    internal const val HIDDEN_DRAFT_FAILED = "下書きに残せませんでした"
  }
}
