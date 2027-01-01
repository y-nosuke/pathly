package com.pathly.presentation.stops

import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.SameFacilityPending
import com.pathly.domain.query.StopView
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.LiveStopUseCase
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.presentation.common.failureMessage
import com.pathly.presentation.history.SameFacilityReview
import com.pathly.presentation.history.TrackStopActions
import com.pathly.presentation.places.PlaceEditActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 経路の立ち寄りを直す（経路詳細と記録画面のシートで共有する）。名前・メモ・行きたい・滞在時間・削除と取り消し・
 * まとめる・場所を取得と、場所を取得したときの同じ施設の確認待ち（→ adr/0037）。
 * 経路詳細は、確定した立ち寄りの行の操作を下書きに溜める形に差し替え、ここからは立ち寄り中の行の操作と「場所を取得」だけを使う（→ adr/0081）。
 *
 * 画面ごとに違うところは持ち主の ViewModel から受ける:
 * - [trackId]: 対象の経路（開いている経路・記録中の経路）。null の間は何もしない。
 * - [placeEdit]: 同じ施設の確認待ちを「まとめる」（場所の編集と同じ取り消しのスナックバーに乗せる）。
 * - [onError]: 失敗（と、場所を引き直して決められなかったこと）を出す先。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StopEditActions internal constructor(
  private val scope: CoroutineScope,
  private val placeQueries: PlaceQueries,
  private val stopEditUseCase: StopEditUseCase,
  private val liveStopUseCase: LiveStopUseCase,
  private val placeEditUseCase: PlaceEditUseCase,
  private val resolvePlaceName: ResolvePlaceNameUseCase,
  trackId: Flow<Uuid?>,
  private val placeEdit: PlaceEditActions,
  private val onError: (String) -> Unit,
) {
  private val trackId: StateFlow<Uuid?> = trackId.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

  /**
   * 立ち寄りを直す先の経路（最後に出していた経路）。記録を止めて [trackId] が null になった後も、開いたままの行の操作を
   * その経路へ向ける（立ち寄りの id はその経路のもの）。
   */
  private val editTrackId: StateFlow<Uuid?> = trackId.filterNotNull().stateIn(scope, SharingStarted.Eagerly, null)

  /** 未取得（googlePlaceId 無し）の place 件数。「場所を取得」の帯を出すのに使う。 */
  val unresolvedCount: StateFlow<Int> = this.trackId
    .flatMapLatest { id -> if (id == null) flowOf(0) else placeQueries.observeUnresolvedCountForTrack(id) }
    .stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

  /** この経路の、同じ施設の確認待ち（→ adr/0037）。 */
  val sameFacilityPending: StateFlow<List<SameFacilityPending>> = this.trackId
    .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else placeQueries.observeSameFacilityPending(id) }
    .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

  private val _sameFacilityDialogOpen = MutableStateFlow(false)

  /** 直近の削除・統合の取り消しの番号（スナックバーの「取り消す」で使う。もっと新しい控えがあれば、取り消しは何もしない）。 */
  private var lastUndoToken: UndoToken? = null

  /** 実行中の削除・統合（取り消しは、これが終わって番号が決まってから行う）。 */
  private var pendingChange: Job? = null

  /** 確認待ちを 1 件ずつ聞くダイアログを出しているか。 */
  val sameFacilityDialogOpen: StateFlow<Boolean> = _sameFacilityDialogOpen.asStateFlow()

  /** 立ち寄りの行・まとめて選んだときの操作（画面に渡すまとまり。作り直さないよう 1 つだけ持つ）。 */
  val actions = TrackStopActions(
    onEditPlaceName = { stop, name -> updatePlaceName(stop.place.id, name) },
    onEditNote = ::updateStopNote,
    onToggleWishlist = { stop -> toggleWishlist(stop.place.id) },
    onUpdateDuration = ::updateStopDuration,
    onDelete = ::deleteStops,
    onMerge = ::mergeStops,
    onUndo = ::undoStopChange,
    onResolveNames = ::resolveNames,
    onEditLiveNote = ::updateLiveStopNote,
    onUpdateLiveArrival = ::updateLiveStopArrival,
    onDismissLive = ::dismissLiveStop,
  )

  init {
    // 確認待ちを全部答え終えたら閉じる（開いたままだと、あとで裏の名前付けが見つけた分で勝手に開く）。
    scope.launch {
      sameFacilityPending.map { it.isEmpty() }.distinctUntilChanged().collect { empty ->
        if (empty) _sameFacilityDialogOpen.value = false
      }
    }
  }

  /** 画面に渡す同じ施設の確認待ちのまとまり（[pending]・[dialogOpen] は画面で購読した値を渡す）。 */
  fun sameFacilityReview(pending: List<SameFacilityPending>, dialogOpen: Boolean) = SameFacilityReview(
    pending = pending,
    dialogOpen = dialogOpen,
    onOpen = ::openSameFacilityDialog,
    onDismiss = ::dismissSameFacilityDialog,
    onMerge = ::mergeSameFacility,
  )

  /** 場所の名前を変える（その場所の全ての訪問に効く）。 */
  fun updatePlaceName(placeId: Uuid, name: String) {
    scope.launch {
      try {
        placeEditUseCase.rename(placeId, name)
      } catch (e: Exception) {
        onError(failureMessage("名前を変えられませんでした", e))
      }
    }
  }

  /** 立ち寄り（訪問）のメモを更新する（stop 単位。空文字なら消す）。 */
  fun updateStopNote(stopId: Uuid, note: String?) {
    val id = editTrackId.value ?: return
    scope.launch { stopEditUseCase.editNote(id, stopId, note) }
  }

  /**
   * 立ち寄りの行の旗から、その場所の「行きたい」をワンタップで付け外しする。
   * 付け外しの判断は DB の今の状態で行う（[PlaceEditUseCase.toggleWishlist]）。
   * 旗の見た目は登録済みの場所の一覧の更新で変わるので、成功時のメッセージは出さない（場所タブと同じ）。
   */
  fun toggleWishlist(placeId: Uuid) {
    scope.launch {
      try {
        placeEditUseCase.toggleWishlist(placeId)
      } catch (e: Exception) {
        onError(failureMessage("行きたいを変えられませんでした", e))
      }
    }
  }

  /**
   * 立ち寄り（訪問）の滞在期間を手で直す。GPS 点・補正後の点は触らない（→ adr/0024）。
   * 他の立ち寄りと期間が重なっても（入れ子でも）そのまま保存する。
   */
  fun updateStopDuration(stopId: Uuid, arrivalTime: Date, departureTime: Date) {
    val id = editTrackId.value ?: return
    scope.launch { stopEditUseCase.changePeriod(id, stopId, arrivalTime, departureTime) }
  }

  /**
   * 立ち寄り（訪問）を削除する（1件でも複数でも同じ）。参照が無くなった場所は自動で場所ごと削除し、
   * 他の履歴で使われている／行きたい登録がある場所は「この訪問だけ」消して保持する。
   * 確認ダイアログは出さず即時削除し、画面側のスナックバーから [undoStopChange] で取り消せる。
   */
  fun deleteStops(stopIds: List<Uuid>) {
    if (stopIds.isEmpty()) return
    val id = editTrackId.value ?: return
    lastUndoToken = null
    pendingChange = scope.launch { lastUndoToken = stopEditUseCase.delete(id, stopIds).undoToken }
  }

  /**
   * 選んだ立ち寄り（訪問）を1件にまとめる。同じ場所への訪問が2件以上あるときだけ成立し、
   * 混ざっていれば何もしない。確認ダイアログは出さず即時実行し、画面側のスナックバーから
   * [undoStopChange] で取り消せる（削除と同じ流儀）。
   */
  fun mergeStops(stopIds: List<Uuid>) {
    if (stopIds.size < 2) return
    val id = editTrackId.value ?: return
    lastUndoToken = null
    pendingChange = scope.launch {
      val result = stopEditUseCase.merge(id, stopIds)
      if (result == null) onError("同じ場所への立ち寄りだけまとめられます") else lastUndoToken = result.undoToken
    }
  }

  /**
   * 直近の削除・統合を取り消して元に戻す（スナックバーの「取り消す」）。削除・統合がまだ終わっていなければ、終わるのを待つ。
   * 記録中の検出などが同じ経路を書いた後は戻せない（戻すと新しい立ち寄りを消す）ので、そう知らせる。
   */
  fun undoStopChange() {
    val pending = pendingChange
    scope.launch {
      pending?.join()
      val token = lastUndoToken ?: return@launch
      lastUndoToken = null
      if (!stopEditUseCase.undo(token)) onError("元に戻せませんでした（その後に経路が変わりました）")
    }
  }

  /**
   * 未取得の場所を Places で取り直す（手動・googlePlaceId 無しが対象）。
   *
   * 同じ施設を既に他の場所が持っていると施設情報は付かない（→ adr/0025）。その場で操作したので、
   * まとめるか別のまま残すかをその場で聞く（→ adr/0037）。
   */
  fun resolveNames() {
    val id = trackId.value ?: return
    scope.launch {
      try {
        val result = resolvePlaceName.resolveAgain(id)
        if (result.refused > 0) _sameFacilityDialogOpen.value = true
        // 帯が残ったまま何も起きないように見えないよう、決められなかったことを知らせる。
        if (result.notFound > 0) onError("${result.notFound}件は施設を決められませんでした。立ち寄りの行から場所を選んでください")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        onError(failureMessage("場所を取得できませんでした", e))
      }
    }
  }

  /** 訪問のメモを直す。立ち寄り中（まだ保存していない・id が 0）なら、確定した立ち寄りに入るよう覚えておく。 */
  fun updateNote(stop: StopView, note: String?) {
    if (stop.isLive) {
      updateLiveStopNote(note)
    } else {
      updateStopNote(stop.id, note)
    }
  }

  /** 立ち寄り中のメモ（確定した立ち寄りに入る。空なら消す）。 */
  fun updateLiveStopNote(note: String?) {
    val id = trackId.value ?: return
    editLiveStop("メモを保存できませんでした") { liveStopUseCase.editNote(id, note) }
  }

  /** 立ち寄り中の到着時刻を直す（出発は離れたときに決まる）。 */
  fun updateLiveStopArrival(arrivalTime: Date) {
    val id = trackId.value ?: return
    editLiveStop("到着時刻を変えられませんでした") { liveStopUseCase.editArrival(id, arrivalTime) }
  }

  /** 立ち寄り中をやめる（誤検知の取り消し。離れるまで同じ滞在を立ち寄りにしない）。 */
  fun dismissLiveStop() {
    val id = trackId.value ?: return
    editLiveStop("立ち寄り中をやめられませんでした") { liveStopUseCase.dismiss(id) }
  }

  private fun editLiveStop(failure: String, edit: suspend () -> Unit) {
    scope.launch {
      try {
        edit()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        onError(failureMessage(failure, e))
      }
    }
  }

  /** 同じ施設の確認待ちを聞くダイアログを開く（「確認待ち」の帯）。 */
  fun openSameFacilityDialog() {
    _sameFacilityDialogOpen.value = true
  }

  /** 「あとで」: 決めずに閉じる（確認待ちのまま残る）。 */
  fun dismissSameFacilityDialog() {
    _sameFacilityDialogOpen.value = false
  }

  /**
   * 確認待ちの場所を相手にまとめる（→ adr/0037）。スナックバーの「取り消す」で戻せる。
   * ダイアログは開いたままにし、残りがあれば次の 1 件を聞く。
   */
  fun mergeSameFacility(pending: SameFacilityPending) {
    placeEdit.mergeIntoSameFacility(pending.placeId, pending.placeName, pending.other)
  }
}

/** 立ち寄り中（まだ保存していない）の行か。保存していない立ち寄りは id が 0（→ RecordingQueries.observeCurrentStop）。 */
internal val StopView.isLive: Boolean get() = id == Uuid.NIL

/**
 * 立ち寄り中の行の ⋮ の操作（記録画面と経路詳細で共通）。保存前でもできることだけ: メモ・場所の名前・到着時刻・
 * 場所の選び直し・立ち寄り中をやめる。
 */
internal data class LiveStopActions(
  val onEditNote: (StopView) -> Unit = {},
  val onEditName: (StopView) -> Unit = {},
  val onEditArrival: (StopView) -> Unit = {},
  val onReassign: (StopView) -> Unit = {},
  val onDismiss: (StopView) -> Unit = {},
)
