package com.pathly.presentation.plans

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.di.ComputeDispatcher
import com.pathly.domain.model.GeoBounds
import com.pathly.domain.model.GpsTrack
import com.pathly.domain.model.MapRegion
import com.pathly.domain.model.PlacePrediction
import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanActuals
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.model.PlanCompletion
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanHistoryLog
import com.pathly.domain.model.PlanPlace
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.newPlanDetail
import com.pathly.domain.model.normalized
import com.pathly.domain.model.sameContentAs
import com.pathly.domain.model.withDates
import com.pathly.domain.model.withDayRemoved
import com.pathly.domain.model.withItemMovedToDay
import com.pathly.domain.model.withItemRemoved
import com.pathly.domain.model.withItemUpdated
import com.pathly.domain.model.withMemoAdded
import com.pathly.domain.model.withOrder
import com.pathly.domain.model.withPlacesAdded
import com.pathly.domain.model.withTitleAndNote
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.repository.GpsTrackRepository
import com.pathly.domain.repository.LiveStopRepository
import com.pathly.domain.repository.PlaceSearchRepository
import com.pathly.domain.repository.StopRepository
import com.pathly.domain.repository.WishlistRepository
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.tracking.MapSearchMode
import com.pathly.presentation.tracking.RegionMarkerActions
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.util.Date
import javax.inject.Inject

/**
 * 一つ戻す・進めるで戻す先（→ docs/specs/plans.md の「一つ戻す・進める」）。
 * 計画の中身と、外す・結び付ける予定の経路（どれも保存まで入らない編集）。
 */
data class PlanEditSnapshot(val detail: PlanDetail, val unlinkTrackIds: Set<Long>, val linkTrackIds: Set<Long> = emptySet()) {
  /** [trackId] を結び付ける（[linked]）・外すことにした中身。外す予定・結び付ける予定を打ち消すだけのこともある。 */
  internal fun withTrackLinked(trackId: Long, linked: Boolean): PlanEditSnapshot = if (linked) {
    if (trackId in unlinkTrackIds) copy(unlinkTrackIds = unlinkTrackIds - trackId) else copy(linkTrackIds = linkTrackIds + trackId)
  } else {
    if (trackId in linkTrackIds) copy(linkTrackIds = linkTrackIds - trackId) else copy(unlinkTrackIds = unlinkTrackIds + trackId)
  }
}

/**
 * 計画の詳細で編集している中身（→ docs/specs/plans.md の「保存と下書き」）。
 *
 * 編集は [detail]（画面の中の下書き）にだけ入り、「保存」で計画に、「下書きに残す」で下書きに書く。
 */
data class PlanEditState(
  /** 今の中身。 */
  val detail: PlanDetail,
  /** 保存済みの中身（一度も保存していなければ null）。 */
  val saved: PlanDetail?,
  /** 最後に書いた中身（保存か下書き）。戻るときに聞くかの基準。 */
  val persisted: PlanDetail,
  /** 下書きの id と保存した日時（下書きが無ければ null）。 */
  val draftId: Long? = null,
  val draftUpdatedAt: Date? = null,
  /**
   * 外す予定の経路（手で外した・日付の変更で「結び付きを外す」を選んだ）。見た目では外し、「保存」で実際に外す。結び付きの変更も編集に数える。
   */
  val unlinkTrackIds: Set<Long> = emptySet(),
  /** 最後に書いた（下書きに残した）ときの [unlinkTrackIds]。 */
  val persistedUnlinkTrackIds: Set<Long> = emptySet(),
  /** 結び付ける予定の経路（見た目では結び付け、「保存」で実際に結び付ける）。 */
  val linkTrackIds: Set<Long> = emptySet(),
  /** 最後に書いた（下書きに残した）ときの [linkTrackIds]。 */
  val persistedLinkTrackIds: Set<Long> = emptySet(),
  /** 一つ戻すで戻る先（古い順。最後が直前の操作の前）。保存・下書きを捨てるで空になる。 */
  val undoStack: List<PlanEditSnapshot> = emptyList(),
  /** 一つ進めるで進む先（最後が直前に戻した操作の後）。新しい操作で空になる。 */
  val redoStack: List<PlanEditSnapshot> = emptyList(),
  /**
   * 保存を書いている最中（→ adr/0066）。この間は中身を見せたまま編集を受け付けず、［保存］は「保存中…」で押せない。
   * 書けたら保存した中身で作り直し、書けなかったら下書き（[detail]）をそのまま残す。
   */
  val isSaving: Boolean = false,
) {
  val isNew: Boolean get() = saved == null

  val canUndo: Boolean get() = undoStack.isNotEmpty()
  val canRedo: Boolean get() = redoStack.isNotEmpty()

  internal val snapshot: PlanEditSnapshot get() = PlanEditSnapshot(detail, unlinkTrackIds, linkTrackIds)

  private fun restored(to: PlanEditSnapshot): PlanEditState = copy(detail = to.detail, unlinkTrackIds = to.unlinkTrackIds, linkTrackIds = to.linkTrackIds)

  /** [next] の中身にする。中身が変わったら、今の中身を一つ戻すの先に積み、進めるの先は捨てる（変わらなければ数えない）。 */
  internal fun edited(next: PlanEditSnapshot): PlanEditState {
    if (next.detail.sameContentAs(detail) && next.unlinkTrackIds == unlinkTrackIds && next.linkTrackIds == linkTrackIds) return this
    return restored(next).copy(
      undoStack = (undoStack + snapshot).takeLast(UNDO_LIMIT),
      redoStack = emptyList(),
    )
  }

  /** 一つ戻す（戻す先が無ければそのまま）。 */
  internal fun undone(): PlanEditState {
    val back = undoStack.lastOrNull() ?: return this
    return restored(back).copy(undoStack = undoStack.dropLast(1), redoStack = redoStack + snapshot)
  }

  /** 一つ進める（進む先が無ければそのまま）。 */
  internal fun redone(): PlanEditState {
    val forward = redoStack.lastOrNull() ?: return this
    return restored(forward).copy(undoStack = undoStack + snapshot, redoStack = redoStack.dropLast(1))
  }

  /** 結び付きを変える予定がある（外す・結び付ける）。 */
  private val changesLinks: Boolean get() = unlinkTrackIds.isNotEmpty() || linkTrackIds.isNotEmpty()

  /** 保存できる（保存済みと違う・結び付きを変える。新しい計画は中身があれば）。 */
  val canSave: Boolean get() = saved?.let { !detail.sameContentAs(it) || changesLinks } ?: (draftId != null || hasUnsavedChanges)

  /** 戻るときに聞く（最後に書いた中身・結び付きの予定から変えた）。 */
  val hasUnsavedChanges: Boolean get() = !detail.sameContentAs(persisted) || unlinkTrackIds != persistedUnlinkTrackIds || linkTrackIds != persistedLinkTrackIds

  /** シートの下端の操作の行（戻す・進める・下書き・保存）を出す。押せるもの（保存・下書き・戻す・進める）があるときだけ。 */
  val showsEditActions: Boolean get() = canSave || hasUnsavedChanges || canUndo || canRedo

  companion object {
    /** 一つ戻すで戻れる数（古いものから捨てる）。 */
    const val UNDO_LIMIT = 50
  }
}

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

  /** 保存・下書き・破棄を済ませて、画面を離れる。 */
  data object Leave : PlanDetailEvent
}

/** 計画の詳細（→ docs/specs/plans.md の「計画の詳細」）。 */
@HiltViewModel
class PlanDetailViewModel @Inject constructor(
  private val planQueries: PlanQueries,
  private val planEdit: PlanEditUseCase,
  private val savedStateHandle: SavedStateHandle,
  placeEditUseCase: PlaceEditUseCase,
  wishlistRepository: WishlistRepository,
  private val placeSearchRepository: PlaceSearchRepository,
  gpsTrackRepository: GpsTrackRepository,
  stopRepository: StopRepository,
  liveStopRepository: LiveStopRepository,
  @ComputeDispatcher computeDispatcher: CoroutineDispatcher,
  // 保存した後に「完了にしますか？」の条件に当たっていれば聞く（→ docs/specs/plans.md の「完了にするか聞く」）。
  private val completion: PlanCompletionUseCase,
) : ViewModel() {

  private val logger = Logger("PlanDetailViewModel")
  private val planIdArg: Long get() = savedStateHandle.get<Long>(ARG_PLAN_ID) ?: 0L
  private val draftIdArg: Long? get() = savedStateHandle.get<Long>(ARG_DRAFT_ID)?.takeIf { it > 0 }

  private val _state = MutableStateFlow<PlanDetailState>(PlanDetailState.Loading)

  val state: StateFlow<PlanDetailState> = _state.asStateFlow()

  /** 場所の名前とアンカーの座標（足した場所を名前・地図に出すのに使う）。 */
  val places: StateFlow<Map<Long, PlanPlace>> = planQueries.observePlanPlaces()
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

  /**
   * 計画と実績: 結び付いた経路・行った場所・記録中の経路・重ねる線（→ docs/specs/plans.md の「計画と実績」）。
   * 結び付きは保存済みの計画のものに、保存までの予定（外す・結び付ける）を重ねる。
   */
  internal val actuals = PlanDetailActuals(
    savedPlanId = _state.map { (it as? PlanDetailState.Loaded)?.edit?.saved?.plan?.id ?: 0L },
    pendingLinks = _state.map { s -> (s as? PlanDetailState.Loaded)?.edit?.let { PendingLinks(it.linkTrackIds, it.unlinkTrackIds) } ?: PendingLinks() },
    planQueries = planQueries,
    gpsTrackRepository = gpsTrackRepository,
    stopRepository = stopRepository,
    liveStopRepository = liveStopRepository,
    scope = viewModelScope,
    computeDispatcher = { computeDispatcher },
  )

  /** 選んでいる日（null は「すべて」）。 */
  val selectedDay: StateFlow<Int?> = savedStateHandle.getStateFlow<Int?>(KEY_SELECTED_DAY, null)

  private val _events = MutableSharedFlow<PlanDetailEvent>(extraBufferCapacity = 4)
  val events: SharedFlow<PlanDetailEvent> = _events.asSharedFlow()

  // 足した行に振る仮の id（保存すると本当の id になる）。
  private var nextTempId = -1_000_000L

  // 新しく登録した場所を足す日（登録のボタンを押した順）。登録の結果が届いた順に先頭から使う。
  // 1 つの値にすると、続けて登録したときに後の日で上書きされ、先の場所が違う日に入る。
  private val registerDays = ArrayDeque<Int>()

  // 地図に見えている登録済みの場所（番号のマーカー・レイヤーで出した場所）。近接確認でこれらは確かめない。
  private var placeIdsShownOnMap: Set<Long> = emptySet()

  /**
   * 計画の詳細から場所を新しく登録する（地図のタップ・検索 → docs/specs/plans.md の「場所を足す」）。
   * 登録の結果の場所（相乗り・近接確認での紐付けも）を、[registerDay] の日の末尾に足す。
   */
  val placeEdit = PlaceEditActions(
    scope = viewModelScope,
    placeEditUseCase = placeEditUseCase,
    wishlistRepository = wishlistRepository,
    placeSearchRepository = placeSearchRepository,
    shownOnMap = { { place -> place.placeId in placeIdsShownOnMap } },
    placeNameOf = { placeId -> places.value[placeId]?.name },
    // 登録の一言は出さず、足したことを [onPlaceRegistered] で知らせる。
    onMessage = {},
    onError = {
      // 登録が失敗したら、待っている足す日を捨てる（後の登録が古い日に入らないように）。
      registerDays.clear()
      _events.tryEmit(PlanDetailEvent.Failed(it))
    },
    onRegistered = ::onPlaceRegistered,
    onRegisterCancelled = { registerDays.removeFirstOrNull() },
  )

  /** 検索窓で出した地域の目印（保存しない。計画の画面を閉じれば消える）。 */
  val regionMarkers = RegionMarkerActions()

  private val selectedMapSearchMode = MutableStateFlow(MapSearchMode.Place)

  /** 検索窓の「場所｜地域」で最後に選んだほう（この画面の間だけ）。 */
  internal val mapSearchMode: StateFlow<MapSearchMode> = selectedMapSearchMode.asStateFlow()

  internal fun setMapSearchMode(mode: MapSearchMode) {
    selectedMapSearchMode.value = mode
  }

  init {
    load()
    keepPlacesFresh()
  }

  /**
   * 行が持つ場所の名前・座標を、場所の一覧の今の値に合わせる（場所の名前は場所のもの → docs/specs/plans.md）。
   * 施設を登録すると、名前は Google から引いた後で入るので、足した直後の行は名前が無く緯度経度で出てしまう。
   * 中身の比べ方（保存できるか）は場所の id しか見ないので、取り直しても「変更あり」にはならない。
   */
  private fun keepPlacesFresh() {
    viewModelScope.launch {
      places.collect { known ->
        _state.update { s ->
          if (s !is PlanDetailState.Loaded) return@update s
          val fresh = s.edit.detail.withFreshPlaces(known)
          if (fresh === s.edit.detail) s else s.copy(edit = s.edit.copy(detail = fresh))
        }
      }
    }
  }

  /** 行が持つ場所を [known] の今の値にする（変わらなければ同じものを返す）。 */
  private fun PlanDetail.withFreshPlaces(known: Map<Long, PlanPlace>): PlanDetail {
    val fresh = items.map { item ->
      val place = item.place?.let { known[it.placeId] }
      if (place != null && place != item.place) item.copy(place = place) else item
    }
    return if (fresh == items) this else copy(items = fresh)
  }

  private fun load() {
    viewModelScope.launch {
      val saved = if (planIdArg != 0L) planQueries.loadPlan(planIdArg) else null
      val draft = if (planIdArg != 0L || draftIdArg != null) planQueries.loadDraft(planIdArg, draftIdArg) else null
      _state.value = when {
        draft != null -> {
          PlanDetailState.Loaded(
            PlanEditState(
              draft.detail,
              saved,
              draft.detail,
              draft.draftId,
              draft.updatedAt,
              unlinkTrackIds = draft.unlinkTrackIds,
              persistedUnlinkTrackIds = draft.unlinkTrackIds,
              linkTrackIds = draft.linkTrackIds,
              persistedLinkTrackIds = draft.linkTrackIds,
            ),
          )
        }

        saved != null -> PlanDetailState.Loaded(PlanEditState(saved, saved, saved))

        planIdArg == 0L && draftIdArg == null -> newPlanDetail(NEW_PLAN_TITLE).let { PlanDetailState.Loaded(PlanEditState(it, null, it)) }

        else -> PlanDetailState.Missing
      }
    }
  }

  private val edit: PlanEditState? get() = (_state.value as? PlanDetailState.Loaded)?.edit

  /** 計画の中身を変える（1 回が一つ戻すの 1 つ → docs/specs/plans.md の「一つ戻す・進める」）。 */
  private fun change(transform: (PlanDetail) -> PlanDetail) = editSnapshot { it.copy(detail = transform(it.detail)) }

  private fun editSnapshot(transform: (PlanEditSnapshot) -> PlanEditSnapshot) {
    // 書いている間の編集は受け付けない（書き終えると保存した中身で作り直すので、消えてしまう）。
    _state.update { s -> if (s is PlanDetailState.Loaded && !s.edit.isSaving) s.copy(edit = s.edit.edited(transform(s.edit.snapshot))) else s }
  }

  /** 一つ戻す。 */
  fun undo() = travel { it.undone() }

  /** 一つ進める。 */
  fun redo() = travel { it.redone() }

  private fun travel(step: (PlanEditState) -> PlanEditState) {
    _state.update { s ->
      if (s !is PlanDetailState.Loaded || s.edit.isSaving) return@update s
      // 控えの場所の名前・座標は古いことがあるので、場所の一覧の今の値に合わせる（名前の取り直しは操作に数えない）。
      val moved = step(s.edit)
      s.copy(edit = moved.copy(detail = moved.detail.withFreshPlaces(places.value)))
    }
    // 戻した結果、選んでいた日が無くなったら「すべて」に戻す。
    val dayCount = edit?.detail?.plan?.dayCount ?: return
    val day = selectedDay.value
    if (day != null && day > dayCount) selectDay(null)
  }

  fun selectDay(day: Int?) {
    savedStateHandle[KEY_SELECTED_DAY] = day
  }

  fun updateTitleAndNote(title: String, note: String?) = change { it.withTitleAndNote(title.trim().ifEmpty { NEW_PLAN_TITLE }, note?.trim()) }

  /** 日付のある保存済みの計画（日付の重なりを見るため。中止の計画は関係しない → docs/specs/plans.md の「計画の日付の重なり」）。 */
  private val datedPlans: StateFlow<List<Plan>> = planQueries.observeDatedPlans()
    .map { plans -> plans.filter { it.status != PlanStatus.CANCELLED } }
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  /**
   * 保存済みの計画の今の状態（→ docs/specs/plans.md の「計画の状態」）。結び付け・完了・中止で変わるので、保存済みの中身とは別に DB から見続ける。
   * 一度も保存していない計画は null。
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  val savedPlan: StateFlow<Plan?> = _state.map { (it as? PlanDetailState.Loaded)?.edit?.saved?.plan?.id ?: 0L }
    .distinctUntilChanged()
    .flatMapLatest { id -> if (id == 0L) flowOf(null) else planQueries.observePlan(id) }
    .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  /**
   * 詳細の上の帯に出す、当たっている完了の条件の一言（→ docs/specs/plans.md の「完了にするか聞く」）。
   * 保存済みの中身と結び付きで見る（編集中の予定は入れない）。完了の候補でない・どれにも当たらなければ null。
   * 「もう聞かない」にした計画にも出す（割り込まないので）。
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  val completionBanner: StateFlow<String?> = combine(
    savedPlan,
    _state.map { (it as? PlanDetailState.Loaded)?.edit?.saved?.items }.distinctUntilChanged(),
    savedPlan.map { it?.id ?: 0L }.distinctUntilChanged().flatMapLatest { id ->
      if (id == 0L) flowOf(emptySet()) else planQueries.observePlanTracks(id).map { links -> links.mapTo(HashSet()) { it.trackId } }
    },
    planQueries.observeTrackStarts(),
    planQueries.observeTrackVisits(),
  ) { plan, items, linked, starts, visits ->
    if (plan == null || items == null) null else PlanCompletion.check(PlanDetail(plan, items), linked, starts, visits, LocalDate.now())?.message
  }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

  /** 手で完了・中止にする（保存を待たず、すぐ入る。確認もスナックバーも出さない → docs/specs/plans.md の「手で完了・中止にする」）。 */
  fun setStatus(status: PlanStatus) {
    val planId = edit?.saved?.plan?.id ?: return
    io("状態を変えられませんでした") { planEdit.setStatus(planId, status) }
  }

  /** 手で付けた完了・中止を取り消す。中止を取り消すと日付が重なるときは取り消さない（画面は押せなくしている）。 */
  fun undoStatus() {
    val plan = savedPlan.value ?: return
    if (plan.status == PlanStatus.CANCELLED && cancelUndoOverlap() != null) return
    io("取り消せませんでした") { planEdit.undoStatus(plan.id) }
  }

  /** 中止を取り消すと日付が重なるほかの計画（無ければ null。保存済みの日付で見る）。 */
  fun cancelUndoOverlap(): Plan? {
    val plan = savedPlan.value?.takeIf { it.status == PlanStatus.CANCELLED } ?: return null
    return PlanActuals.overlappingPlan(plan, datedPlans.value)
  }

  /** [startDate] と [dayCount] にしたとき、日が重なるほかの保存済みの計画（無ければ null）。 */
  fun overlappingPlan(startDate: LocalDate?, dayCount: Int): Plan? {
    val plan = edit?.detail?.plan ?: return null
    return PlanActuals.overlappingPlan(plan.copy(startDate = startDate, dayCount = dayCount), datedPlans.value)
  }

  /** [startDate] と [dayCount] にしたとき、日付の外になる結び付いた経路（今結び付いて見えているもの。日付なしなら無い）。 */
  fun tracksOutside(startDate: LocalDate?, dayCount: Int): List<GpsTrack> {
    val plan = edit?.detail?.plan ?: return emptyList()
    val range = PlanActuals.rangeMillis(plan.copy(startDate = startDate, dayCount = dayCount)) ?: return emptyList()
    return actuals.state.value.linked.map { it.track }.filter { it.startTime.time !in range }
  }

  fun setDates(startDate: LocalDate?, dayCount: Int, unlinkOutside: Boolean = false) {
    val outside = if (unlinkOutside) tracksOutside(startDate, dayCount).map { it.id } else emptyList()
    // 日付と「結び付きを外す」は 1 つの操作（一つ戻すで一緒に戻る）。
    editSnapshot { s -> outside.fold(s.copy(detail = s.detail.withDates(startDate, dayCount))) { acc, id -> acc.withTrackLinked(id, linked = false) } }
    // 選んでいた日が無くなったら「すべて」に戻す。
    val day = selectedDay.value
    if (day != null && day > dayCount) selectDay(null)
  }

  /** 地図に見えている登録済みの場所（近接確認で確かめない場所）を画面から受ける。 */
  fun setPlacesShownOnMap(placeIds: Set<Long>) {
    placeIdsShownOnMap = placeIds
  }

  /** 登録のシートで「登録して N日目に足す」を押した（登録が済んだら [day] に足す）。 */
  fun prepareRegister(day: Int) {
    registerDays.addLast(day)
  }

  /** 地図の上の検索窓を開いたとき: 検索のセッションを始める（候補〜確定を 1 セッションにまとめて課金を抑える）。 */
  fun startPlaceSearch() {
    placeSearchRepository.startSession()
  }

  /** 検索窓: 施設の候補。開いたときに地図に映っていた範囲 [bias] の中を優先する。 */
  suspend fun predictPlacesNear(query: String, bias: GeoBounds?): List<PlacePrediction> = placeSearchRepository.predict(query, bias)

  /** 検索窓: 地名の候補（地域だけに絞る）。 */
  suspend fun predictRegions(query: String, bias: GeoBounds?): List<PlacePrediction> = placeSearchRepository.predict(query, bias, regionsOnly = true)

  /** 地域へ移動: 選んだ地名の範囲と中心。取れなければ null。 */
  suspend fun fetchRegion(placeId: String): MapRegion? = placeSearchRepository.fetchRegion(placeId)

  /**
   * 登録した場所を計画に足す。場所の一覧（[places]）は DB の購読なので、登録した直後はまだ入っていないことがあり、
   * 入るのを待ってから足す。
   */
  private fun onPlaceRegistered(placeId: Long) {
    val day = registerDays.removeFirstOrNull() ?: return
    viewModelScope.launch {
      val place = withTimeoutOrNull(PLACE_WAIT_MILLIS) { places.first { placeId in it }[placeId] }
      val plan = edit?.detail?.plan
      if (place == null || plan == null) {
        _events.tryEmit(PlanDetailEvent.Failed("場所は登録しましたが、計画に足せませんでした"))
        return@launch
      }
      val target = day.coerceIn(1, plan.dayCount)
      // 行が増えたときにその日へ寄せるので、寄せる先を先に知らせる。
      _events.tryEmit(PlanDetailEvent.PlaceAdded(target))
      change { it.withPlacesAdded(target, listOf(place)) { nextTempId-- } }
      val where = if (plan.isDayTrip) "計画" else "${target}日目"
      // 名前の無い地点は名前が座標になるので、名前は添えない（足した行はシートで見える）。
      _events.tryEmit(PlanDetailEvent.Message("${where}に足しました"))
    }
  }

  fun addPlaces(day: Int, placeIds: List<Long>) {
    val known = places.value
    val added = placeIds.mapNotNull { known[it] }
    change { it.withPlacesAdded(day, added) { nextTempId-- } }
  }

  fun addMemo(day: Int, title: String, plannedTime: Int?, note: String?) = change { it.withMemoAdded(day, title.trim(), plannedTime, note?.trim(), nextTempId--) }

  fun updateItem(itemId: Long, title: String?, plannedTime: Int?, stayMinutes: Int?, note: String?) = change { it.withItemUpdated(itemId, title?.trim(), plannedTime, stayMinutes, note?.trim()) }

  fun moveItemToDay(itemId: Long, day: Int) = change { it.withItemMovedToDay(itemId, day) }

  /** 並べ替えた結果（上から順の行の id と、その行が入った日）。 */
  fun reorder(order: List<Pair<Long, Int>>) = change { it.withOrder(order) }

  /** 行を外す（取り消しのスナックバーは出さない。戻すのは一つ戻す → docs/designs/ui-direction.md の「操作の確定のしかた」の②）。 */
  fun removeItem(itemId: Long) = change { it.withItemRemoved(itemId) }

  /** [day] 日目を消す（行は前の日の末尾へ）。 */
  fun removeDay(day: Int) {
    change { it.withDayRemoved(day) }
    val selected = selectedDay.value
    if (selected != null && selected >= day) selectDay(null)
  }

  /**
   * 保存する。画面には残り「保存しました」を出す（→ docs/specs/plans.md の「保存と下書き」）。
   * [leave] なら（戻るときに聞いて［保存］を選んだ）済んだら画面を離れる。
   */
  fun save(leave: Boolean = false) {
    // 書いている間にもう一度押しても、二度は書かない（新しい計画が 2 つできないように）。
    val e = edit ?: return
    if (e.isSaving) return
    // 下書きの間にほかの計画が同じ日に保存されていることがあるので、保存の前にも日付の重なりを見る。
    val plan = e.detail.plan
    overlappingPlan(plan.startDate, plan.dayCount)?.let { other ->
      _events.tryEmit(PlanDetailEvent.Failed("日付が「${other.title}」と重なるので保存できません。日付と日数を変えてください"))
      return
    }
    setSaving(true)
    viewModelScope.launch {
      try {
        // 保存の前の完了の条件（保存の後と比べて、新しく当たったものがあれば聞く → docs/specs/plans.md の「完了にするか聞く」）。
        val today = LocalDate.now()
        val before = if (leave) null else completion.before(e.saved?.plan?.id ?: 0L, today)
        // 結び付ける・外す予定も、保存と一緒に入れる（状態は入れた後で一度だけ求め直す）。
        val planId = planEdit.savePlan(e.detail, e.draftId, e.unlinkTrackIds, e.linkTrackIds)
        // 新しい計画を保存したら、この画面はその計画を指す（アプリが裏で落とされて戻ったときに、保存した計画を開くように）。
        savedStateHandle[ARG_PLAN_ID] = planId
        savedStateHandle[ARG_DRAFT_ID] = 0L
        val saved = planQueries.loadPlan(planId) ?: return@launch
        // 保存した中身で作り直す（書いている間は編集を受け付けていないので、捨てる編集は無い）。
        _state.value = PlanDetailState.Loaded(PlanEditState(saved, saved, saved))
        _events.tryEmit(if (leave) PlanDetailEvent.Leave else PlanDetailEvent.Message("保存しました"))
        // 条件を一つずつ比べ、この保存で新しく当たったものがあれば聞く（「もう聞かない」にした計画・画面を離れるときは聞かない）。
        if (!leave) _completionPrompt.value = completion.checkOnSave(planId, before, today)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Plan operation failed: 保存できませんでした", e)
        _events.tryEmit(PlanDetailEvent.Failed("保存できませんでした"))
      } finally {
        // 書けなかったら下書きを残したまま、編集に戻す（書けたら作り直した状態は保存中でない）。
        setSaving(false)
      }
    }
  }

  private fun setSaving(saving: Boolean) {
    _state.update { s -> if (s is PlanDetailState.Loaded) s.copy(edit = s.edit.copy(isSaving = saving)) else s }
  }

  private val _completionPrompt = MutableStateFlow<PlanCompletePrompt?>(null)

  /** 保存で完了の条件に新しく当たったときの「完了にしますか？」（無ければ null）。 */
  val completionPrompt: StateFlow<PlanCompletePrompt?> = _completionPrompt.asStateFlow()

  /** 「完了にしますか？」に答えた（［完了にする］なら [complete]。「もう聞かない」に付けていたら [stopAsking]）。 */
  fun answerCompletion(complete: Boolean, stopAsking: Boolean) {
    val prompt = _completionPrompt.value ?: return
    _completionPrompt.value = null
    if (!complete && !stopAsking) return
    io("状態を変えられませんでした") { completion.answer(prompt.planId, complete, stopAsking) }
  }

  /** 下書きに残す。[leave] なら済んだら画面を離れ、そうでなければ編集を続ける。 */
  fun saveDraft(leave: Boolean = false) {
    val e = edit ?: return
    // 保存を書いている間は下書きに書かない（保存と入れ違いになる）。
    if (e.isSaving) return
    io("下書きに残せませんでした") {
      val draftId = planEdit.saveDraft(e.draftId, e.detail, e.unlinkTrackIds, e.linkTrackIds)
      savedStateHandle[ARG_DRAFT_ID] = draftId
      // 書いている間に続けた編集は残す（detail は今のまま、persisted だけ書いた中身にする）。
      _state.update { s ->
        if (s !is PlanDetailState.Loaded) return@update s
        s.copy(edit = s.edit.copy(persisted = e.detail, persistedUnlinkTrackIds = e.unlinkTrackIds, persistedLinkTrackIds = e.linkTrackIds, draftId = draftId, draftUpdatedAt = Date()))
      }
      _events.tryEmit(if (leave) PlanDetailEvent.Leave else PlanDetailEvent.Message("下書きに残しました"))
    }
  }

  /** 下書きを捨てて、保存済みの中身に戻す（一度も保存していなければ画面を離れる）。 */
  fun discardDraft() {
    val e = edit ?: return
    if (e.isSaving) return
    io("下書きを捨てられませんでした") {
      e.draftId?.let { planEdit.deleteDraft(it) }
      val saved = e.saved
      if (saved == null) {
        _events.tryEmit(PlanDetailEvent.Leave)
      } else {
        _state.value = PlanDetailState.Loaded(PlanEditState(saved, saved, saved))
        _events.tryEmit(PlanDetailEvent.Message("下書きを捨てました"))
      }
    }
  }

  /**
   * 経路を手で結び付ける・外す（「保存」まで入らない。1 回が一つ戻すの 1 つ → docs/specs/plans.md の「計画と実績」）。
   * 外す予定の経路を結び付け直す・結び付ける予定の経路を外すのは、予定を打ち消すだけ（結び付き方も変えない）。
   */
  fun setTrackLinked(trackId: Long, linked: Boolean) {
    // 今の見た目と同じなら何もしない（もう結び付いている経路を結び付け直して、結び付き方を手に変えないように）。
    if ((trackId in actuals.state.value.linkedTrackIds) == linked) return
    editSnapshot { it.withTrackLinked(trackId, linked) }
  }

  // ---- 変更の履歴（→ docs/specs/plans.md の「変更の履歴」） ----

  private val _history = MutableStateFlow<PlanHistoryLog?>(null)

  /** 変更の履歴（[loadHistory] で読む。読むまでは null）。 */
  val history: StateFlow<PlanHistoryLog?> = _history.asStateFlow()

  private val _historyFailed = MutableStateFlow(false)

  /** 変更の履歴を読めなかった（履歴の画面に出す。詳細のスナックバーはその間見えないため）。 */
  val historyFailed: StateFlow<Boolean> = _historyFailed.asStateFlow()

  /**
   * 変更の履歴を読み直す（履歴の一覧を開いたとき。保存済みの計画だけ）。計画の id は画面の引数から取る
   * （アプリが裏で落とされて戻ったときは、詳細の読み込みより先に履歴の画面が呼ぶため）。
   */
  fun loadHistory() {
    val planId = planIdArg.takeIf { it != 0L } ?: return
    viewModelScope.launch {
      try {
        _history.value = planQueries.loadHistory(planId)
        _historyFailed.value = false
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to load plan history", e)
        _historyFailed.value = true
      }
    }
  }

  /** 「この版から編集する」で置き換えるものがある（保存していない変更か下書きがある）。 */
  val hasEditsToReplace: Boolean get() = edit?.let { it.hasUnsavedChanges || it.draftId != null } == true

  /**
   * 「この版から編集する」: [versionId] の版の中身を、保存していない変更として読み込む（一つ戻すの 1 つ → docs/specs/plans.md の「版を見る」）。
   * もう無い場所の行は読み込めないので外す（下書きを開いたときと同じ）。場所の名前・座標は今の値にする。
   * 読み込めたら true（詳細がまだ読み込み中・版が無ければ false）。
   */
  fun editFromVersion(versionId: Long): Boolean {
    val version = _history.value?.versions?.firstOrNull { it.id == versionId }?.detail ?: return false
    val current = edit?.detail ?: return false
    val known = places.value
    val items = version.items.filter { item -> item.place == null || item.place.placeId in known }
    val dropped = version.items.size - items.size
    val loaded = current.copy(
      plan = current.plan.copy(title = version.plan.title, note = version.plan.note, startDate = version.plan.startDate, dayCount = version.plan.dayCount),
      items = items.map { item -> item.copy(id = nextTempId--, planId = current.plan.id, place = item.place?.let { known[it.placeId] }) },
    ).normalized()
    change { loaded }
    val day = selectedDay.value
    if (day != null && day > loaded.plan.dayCount) selectDay(null)
    // 日付の外になる結び付いた経路は、そのまま残す（外すかは「日付と日数」で選べる）。気付けるように一言に添える。
    val outside = tracksOutside(loaded.plan.startDate, loaded.plan.dayCount).size
    // 版を見る画面から詳細へ戻ってから出す（今は詳細の画面が無く、一言を受け取る人がいない）。
    val notes = listOfNotNull(
      "もう無い場所の行 $dropped 件は外しました".takeIf { dropped > 0 },
      "日付の外の経路 ${outside}本は結び付いたままです".takeIf { outside > 0 },
    )
    _pendingMessage.value = "版を読み込みました" + if (notes.isEmpty()) "" else notes.joinToString("・", prefix = "（", postfix = "）")
    return true
  }

  private val _pendingMessage = MutableStateFlow<String?>(null)

  /** 詳細の画面に戻ったときに出す一言（「この版から編集する」の結果）。出したら [consumePendingMessage]。 */
  val pendingMessage: StateFlow<String?> = _pendingMessage.asStateFlow()

  fun consumePendingMessage() {
    _pendingMessage.value = null
  }

  /** 計画を消す（保存済みのとき）。 */
  fun deletePlan() {
    val e = edit ?: return
    val saved = e.saved ?: return
    io("削除できませんでした") {
      val undoToken = planEdit.deletePlan(saved.plan.id) ?: return@io
      _events.tryEmit(PlanDetailEvent.Deleted(e.detail.plan.title, undoToken))
    }
  }

  private fun io(failure: String, block: suspend () -> Unit) {
    viewModelScope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Plan operation failed: $failure", e)
        _events.tryEmit(PlanDetailEvent.Failed(failure))
      }
    }
  }

  companion object {
    const val ARG_PLAN_ID = "planId"
    const val ARG_DRAFT_ID = "draftId"
    private const val KEY_SELECTED_DAY = "selectedDay"

    /** 登録した場所が場所の一覧に入るのを待つ長さ。 */
    private const val PLACE_WAIT_MILLIS = 5_000L
  }
}
