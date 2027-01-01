package com.pathly.presentation.tracking

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.WishlistFlag
import com.pathly.presentation.common.CloseInfoWindowWithSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.SheetLowerTo
import com.pathly.presentation.common.mapControlsInset
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.stops.AddStopToolbar
import com.pathly.presentation.stops.LiveStopActions
import com.pathly.presentation.stops.ManualStopActions
import com.pathly.presentation.stops.ManualStopHost
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.StopDurationSheet
import com.pathly.presentation.stops.StopEditActions
import com.pathly.presentation.stops.isLive
import kotlin.uuid.Uuid

/**
 * 記録のタブの操作（開始・停止・やることの帯・立ち寄りの行）を組み立てる。シートや地図を開く操作は [screen] に書く。
 *
 * @param onStartTracking 開始（計画を結び付けるかも聞く）。
 * @param onDeleteStop 立ち寄りの削除（取り消しのスナックバーを出す）。
 */
@Composable
internal fun recordTabActions(
  screen: TrackingScreenState,
  recording: RecordingControlState,
  stopEdit: StopEditActions,
  todos: RecordSheetTodos,
  registeredPlaces: List<RegisteredPlace>,
  onStartTracking: () -> Unit,
  onDeleteStop: (StopView) -> Unit,
): RecordTabActions {
  // 滞在時間の編集・場所の選び直しは、対象を地図に出してから始める（地図を見ながら直せるように）。
  fun editDuration(stop: StopView) {
    screen.focusOn(stop)
    screen.durationEditStop = stop
  }
  return RecordTabActions(
    onStartTracking = onStartTracking,
    onStopTracking = { screen.showStopConfirm = true },
    todos = todos,
    onRenameTrack = { screen.renamingTrack = true },
    rowActions = RecordingStopRowActions(
      onFocus = screen::focusOnRow,
      onToggleWishlist = { stop -> stopEdit.toggleWishlist(stop.place.id) },
      onEditName = { stop -> screen.editingStop = stop },
      onEditNote = { stop -> screen.editingNoteStop = stop },
      onEditDuration = ::editDuration,
      canEditDuration = (recording.currentTrack?.smoothedPoints?.size ?: 0) >= 2,
      onReassign = screen::reassign,
      onDelete = onDeleteStop,
      live = LiveStopActions(
        onEditNote = { stop -> screen.editingNoteStop = stop },
        onEditName = { stop -> screen.editingStop = stop },
        onEditArrival = ::editDuration,
        // 場所の選び直しは「今ここを立ち寄り」と同じ候補のシートで（到着はそのまま、場所だけ変わる）。
        onReassign = { stop ->
          screen.manualTarget = ManualStopTarget(stop.place.latitude, stop.place.longitude, ManualStopOrigin.CurrentLocation)
        },
        onDismiss = { stopEdit.dismissLiveStop() },
      ),
    ),
    selection = RecordingStopSelection(
      highlightedId = screen.highlightedStopId,
      scrollToId = screen.scrollToStopId,
      onScrolled = screen::onStopListScrolled,
    ),
    wishlistFlags = remember(registeredPlaces) {
      registeredPlaces.associate { it.placeId to WishlistFlag.of(it.isWishlisted, it.fulfilledWishCount) }
    },
  )
}

/**
 * 立ち寄りを足す浮かぶツールバー（今ここを立ち寄り・地図で指して足す）。記録中に記録のタブのシートが出ている間だけ出し
 * （ハーフ・フル・畳む のどれでも。出すかは呼び出し側が決める）、シートの上端に沿わせる。
 */
@Composable
internal fun BoxScope.TrackingAddStopToolbar(
  screen: TrackingScreenState,
  recording: RecordingControlState,
  uiState: TrackingState,
  recordSheetState: FloatingSheetState,
) {
  AddStopToolbar(
    // 「今ここ」は近くの施設候補から選ばせる。
    onAddHere = {
      recording.currentLocation?.let { loc ->
        screen.manualTarget = ManualStopTarget(loc.latitude, loc.longitude, ManualStopOrigin.CurrentLocation)
      }
    },
    // 立ち寄り中は押せない（今いる立ち寄りを変えるのは、立ち寄り中の行の ⋮ から）。
    addHereEnabled = recording.currentLocation != null && uiState.currentStop == null,
    // 「地図で指す」はモード（ON=地図タップが立ち寄り追加／OFF=場所登録）。
    onMapPick = { screen.manualMode = !screen.manualMode },
    bottomInset = recordSheetState.mapControlsInset(),
    modifier = Modifier.align(Alignment.BottomStart),
    mapPickActive = screen.manualMode,
  )
}

/** 下のシート（記録・履歴・計画のタブ）。主役の開始・停止も記録のタブの中にある（畳むと戻すボタンだけが残る → adr/0044）。 */
@Composable
internal fun BoxScope.TrackingScreenRecordSheet(
  screen: TrackingScreenState,
  layout: RecordSheetLayout,
  recording: RecordingControlState,
  uiState: TrackingState,
  recordActions: RecordTabActions,
  overlayState: TrackOverlayState,
  trackActions: TrackTabActions,
  planOverlay: PlanOverlayUiState,
  onTogglePlan: (planId: Uuid, on: Boolean) -> Unit,
  onSelectTab: (TrackingSheetTab) -> Unit,
) {
  TrackingSheet(
    tab = screen.sheetTab,
    onSelectTab = onSelectTab,
    sheetState = layout.sheetState,
    recording = recording,
    uiState = uiState,
    recordActions = recordActions,
    overlayState = overlayState,
    trackActions = trackActions,
    planOverlay = planOverlay,
    onTogglePlan = onTogglePlan,
    lowerTo = if (layout.raised) SheetLowerTo(layout.naturalHeight) { screen.sheetHeightFloor = 0.dp } else null,
    modifier = Modifier.align(Alignment.BottomCenter),
  )
}

/**
 * 地図の1点タップで開く統一の「場所シート」。未登録の空き地点/POI＝登録、登録済み＝その場で編集。
 * 場所を削除したら「取り消す」を出す（場所一覧・経路詳細と同じ出し方）。記録中のみ「立ち寄りに追加」。
 */
@Composable
internal fun BoxScope.TrackingScreenPlaceSheet(
  screen: TrackingScreenState,
  placeEdit: PlaceEditActions,
  isTracking: Boolean,
  snackbarHostState: SnackbarHostState,
  onOpenTrack: (trackId: Uuid) -> Unit,
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit,
) {
  PlaceEditHost(
    placeEdit = placeEdit,
    target = screen.placeSheetTarget,
    onDismiss = { screen.placeSheetTarget = null },
    // 保存していない変更を聞いて「編集を続ける」なら、入れ替えずに元のシートに戻す。
    onRestoreTarget = { screen.placeSheetTarget = it },
    modifier = Modifier.align(Alignment.BottomCenter),
    infoWindow = screen.infoWindow,
    snackbarHostState = snackbarHostState,
    sheetState = screen.placeSheetState,
    onOpenTrack = onOpenTrack,
    onOpenPlan = onOpenPlan,
    mainPlaceId = null,
    registerOptions = null,
    // この訪問を既存 place にひも付ける手動追加へ流す。
    onAddStop = if (isTracking) {
      { item -> screen.addStopAt(item.place.latitude, item.place.longitude, item.place.id, item.displayName) }
    } else {
      null
    },
  )
}

/** 滞在時間の編集: 地図を見ながら滞在区間を調整する（経路詳細と同じシート）。 */
@Composable
internal fun BoxScope.TrackingScreenDurationSheet(screen: TrackingScreenState, stopEdit: StopEditActions) {
  val stop = screen.durationEditStop ?: return
  val points = screen.durationPoints
  if (points.size < 2) return
  CloseInfoWindowWithSheet(screen.infoWindow)
  StopDurationSheet(
    stop = stop,
    points = points,
    onConfirm = { arrivalIdx, departureIdx ->
      if (stop.isLive) {
        stopEdit.updateLiveStopArrival(points[arrivalIdx].timestamp)
      } else {
        stopEdit.updateStopDuration(stop.id, points[arrivalIdx].timestamp, points[departureIdx].timestamp)
      }
      screen.durationEditStop = null
    },
    arrivalOnly = stop.isLive,
    onCancel = { screen.durationEditStop = null },
    onRangeChange = { start, end -> screen.durationRange = start to end },
    sheetState = screen.durationSheetState,
    modifier = Modifier.align(Alignment.BottomCenter),
  )
}

/** 立ち寄りを足すシート（地図で指した地点・今ここ・登録済みの場所から）。 */
@Composable
internal fun BoxScope.TrackingScreenManualStopSheet(
  screen: TrackingScreenState,
  manualStop: ManualStopActions,
  placeEdit: PlaceEditActions,
  liveStop: StopView?,
) {
  ManualStopHost(
    manualStop = manualStop,
    placeEdit = placeEdit,
    target = screen.manualTarget,
    picker = screen.placePicker,
    points = screen.manualPoints,
    onAdded = { screen.manualTarget = null },
    onCancel = { screen.manualTarget = null },
    onRangeChange = { start, end -> screen.manualRange = start to end },
    modifier = Modifier.align(Alignment.BottomCenter),
    infoWindow = screen.infoWindow,
    sheetState = screen.manualSheetState,
    liveStop = liveStop,
    onSearchPickerArea = screen::searchPickerArea,
  )
}
