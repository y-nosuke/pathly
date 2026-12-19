package com.pathly.presentation.tracking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.CameraMoveStartedReason
import com.pathly.domain.query.StopView
import com.pathly.presentation.common.SwipeDismissSnackbarHost
import com.pathly.presentation.common.toLatLngBounds
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.places.PlaceMessageEffect
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.places.rememberSearchPick
import com.pathly.presentation.stops.ManualStopHost
import com.pathly.ui.theme.PathlySpacing
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/**
 * 記録画面。地図を全面に出し、記録の操作・場所の登録・立ち寄りの手での追加を地図の上に重ねる。下のシートは「記録・履歴・計画」の
 * タブで、記録中の経路・この範囲の経路・重ねる計画を切り替える（→ adr/0057）。
 * 場所の操作の UI は [PlaceEditHost]・[ManualStopHost] がつなぐ（経路詳細・場所タブと同じ）。
 * 画面の中の状態は [TrackingScreenState] に持ち、地図・上の区画・シート・ダイアログはまとまりごとの関数（`TrackingScreen〜`）に分けてある。
 *
 * @param onOpenTrack 場所シートの訪問履歴から、その訪問のお出掛け（経路詳細）を開く。
 * @param onOpenPlan 地図に重ねた計画のマーカーの吹き出しから、その計画の詳細を開く。
 * @param planOverlayViewModel 地図に重ねる計画（今日の計画は自動で → docs/specs/plans.md の「記録画面に重ねる」）。
 * @param trackOverlayViewModel 「この範囲の経路」（地図に映っている範囲の過去の経路を選んで重ねる）。記録まわりとは別の ViewModel。
 * @param mapContent 地図スロット。null（既定）は実マップ（GoogleMap）を描画する。
 *   テストは空スロット（{}）を渡し、GMS 依存の地図描画を避けてオーバーレイだけを検証する。
 */
@Composable
fun TrackingScreen(
  modifier: Modifier = Modifier,
  onRequestPermission: () -> Unit,
  onOpenTrack: (trackId: Uuid) -> Unit = {},
  // 電池の最適化の帯を押したとき（設定タブの「電池の最適化」へ）。
  onOpenSettings: () -> Unit = {},
  onOpenPlan: (planId: Uuid) -> Unit = {},
  viewModel: TrackingViewModel = hiltViewModel(),
  trackOverlayViewModel: TrackOverlayViewModel = hiltViewModel(),
  planLinkPromptViewModel: PlanLinkPromptViewModel = hiltViewModel(),
  planCompletePromptViewModel: PlanCompletePromptViewModel = hiltViewModel(),
  planOverlayViewModel: PlanOverlayViewModel = hiltViewModel(),
  mapContent: (@Composable () -> Unit)? = null,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val recording by viewModel.recording.state.collectAsStateWithLifecycle()
  val showRegisteredPlaces by viewModel.mapPlaces.show.collectAsStateWithLifecycle()
  val registeredPlaces by viewModel.mapPlaces.places.collectAsStateWithLifecycle()
  val mapPlaceFilter by viewModel.mapPlaces.filter.collectAsStateWithLifecycle()
  val overlayState by trackOverlayViewModel.uiState.collectAsStateWithLifecycle()
  val planOverlay by planOverlayViewModel.uiState.collectAsStateWithLifecycle()
  val regionMarkers by viewModel.regionMarkers.state.collectAsStateWithLifecycle()
  val unresolvedCount by viewModel.stopEdit.unresolvedCount.collectAsStateWithLifecycle()
  val sameFacilityPending by viewModel.stopEdit.sameFacilityPending.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  // 結果の一言（「立ち寄りを足しました」「「名前」を登録しました」など）は、ほかの画面と同じく下のスナックバーに出す。
  PlaceMessageEffect(uiState.placeRegisteredMessage, snackbarHostState, viewModel::clearPlaceRegisteredMessage)

  // 保存（確定）中はバックで抜けさせない。抜けられると「保存できていないのに終わった」ように
  // 見える。ただしこれで防げるのはバックだけで、タスクから消す・OS に落とされるのは防げない
  // （そちらは停止後に記録を復活させないことで受け止める → adr/0021）。
  BackHandler(enabled = recording.isFinalizing) { /* 何もしない（保存が終わるまで待たせる） */ }

  // 復帰のたびに権限・電池最適化の状態を再確認（システム設定から戻ったときに反映するため）
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
    viewModel.recording.checkLocationPermission()
    viewModel.recording.checkBatteryOptimization()
    viewModel.recording.checkLocationEnabled()
  }

  TrackingPromptDialogs(viewModel.recording, recording, planLinkPromptViewModel, planCompletePromptViewModel)

  val screen = rememberTrackingScreenState(recording.currentTrack?.smoothedPoints.orEmpty(), recording.isTracking)

  // 地域の目印（チップ・ピン）からその地域の範囲へ寄せ直す（選んだときと同じ合わせ方）。
  fun refitRegion(region: RegionMarker) {
    screen.fitTo(region.bounds.toLatLngBounds())
    viewModel.regionMarkers.focus(region.placeId)
  }

  // 「履歴」のタブ: そのとき地図に映っている範囲で探す（地図を動かすたびには探さない）。
  fun searchTracksInView() {
    screen.visibleGeoBounds()?.let(trackOverlayViewModel::search)
  }

  // 下のシート（記録のタブは、記録中は情報と脇役の操作と立ち寄りの一覧、停止中は小さな段）。ほかのシートが出ている間は下がる。
  val showRecordSheet = recording.hasLocationPermission && screen.placeSheetTarget == null && screen.manualTarget == null &&
    screen.durationEditStop == null
  TrackingScreenEffects(screen, recording.isTracking, showRecordSheet, overlayState, trackOverlayViewModel, planOverlayViewModel)
  // 出ているときだけの「やること」の帯の数（その分だけハーフを高くし、立ち寄りの行を押し出さない）。
  val todoCount = (if (unresolvedCount > 0) 1 else 0) + (if (sameFacilityPending.isNotEmpty()) 1 else 0)
  val hasRecordingStops = uiState.stops.isNotEmpty() || uiState.currentStop != null
  val recordSheet = rememberRecordSheetLayout(screen, recording.isTracking, hasRecordingStops, todoCount)
  // タブを替えるときに読む今の高さ（タブの押下は前の合成のときの値を持ったままのことがあるので、いつも最新を読む）。
  val currentSheetHeight by rememberUpdatedState(recordSheet.height)
  val activeSheet = screen.activeSheet(recordSheet, showRecordSheet)
  // 立ち寄りを足す浮かぶツールバーは、記録中に記録のタブのシートが出ている間だけ（停止中・ほかのタブ・ほかのシートの間は出さない）。
  val showAddStopToolbar = recording.isTracking && showRecordSheet && screen.sheetTab == TrackingSheetTab.RECORD

  // 立ち寄りの削除は確認を出さずにすぐ消し、スナックバーの「取り消す」で戻せる（経路詳細と同じ）。
  val scope = rememberCoroutineScope()
  fun deleteStopWithUndo(stop: StopView) {
    viewModel.stopEdit.deleteStops(listOf(stop.id))
    scope.launch {
      val result = snackbarHostState.showSnackbar(message = "1件を削除しました", actionLabel = "取り消す", duration = SnackbarDuration.Short)
      if (result == SnackbarResult.ActionPerformed) viewModel.stopEdit.undoStopChange()
    }
  }

  // 検索で選んだ場所。登録済みなら、地図の印をその場所の丸い印にする（場所のシートもその場所の編集になる）。
  val searchResult = (screen.placeSheetTarget as? PlaceSheetTarget.NewSearchResult)?.result
  val searchPick = rememberSearchPick(searchResult, registeredPlaces, viewModel.placeEdit::registeredPlaceFor)
  // 地名のチップ。上の下と、検索窓の「場所｜地域」の下（どの地域を出しているかを見ながら探せるよう）に出す。
  val regionChips: @Composable () -> Unit = { TrackingRegionChips(viewModel.regionMarkers, regionMarkers, ::refitRegion) }

  Box(modifier = modifier.fillMaxSize()) {
    if (mapContent != null) {
      mapContent()
    } else {
      TrackingScreenMap(
        screen = screen,
        recording = recording,
        uiState = uiState,
        overlayTracks = overlayState.selected,
        planOverlays = planOverlay.drawings,
        onOpenPlan = onOpenPlan,
        registeredPlaces = shownRegisteredPlaces(showRegisteredPlaces, registeredPlaces, mapPlaceFilter),
        searchResult = searchResult,
        searchPick = searchPick,
        activeSheet = activeSheet,
        showAddStopToolbar = showAddStopToolbar,
        regionMarkers = regionMarkers.markers,
        onRegionMarkerClick = ::refitRegion,
        onFitAllRegions = {
          regionsBounds(regionMarkers.markers)?.let(screen::fitTo)
          viewModel.regionMarkers.unfocus()
        },
      )
    }

    // 立ち寄りを足す脇役の操作は地図に浮かべ、右下の地図の操作と同じ行の左に置く（記録中の記録のタブだけ → adr/0078）。
    if (showAddStopToolbar) TrackingAddStopToolbar(screen, recording, uiState, recordSheet.sheetState)

    TrackingScreenTopArea(
      screen = screen,
      recording = recording,
      errorMessage = uiState.errorMessage,
      mapPlaces = viewModel.mapPlaces,
      mapSearch = viewModel.mapSearch,
      onOpenBatterySettings = onOpenSettings,
      onOpenLocationSettings = viewModel.recording::openLocationSettings,
      regionChips = regionChips,
      onSearchArea = if (screen.placePicker?.canSearchArea == true) screen::searchPickerArea else null,
    )

    // 権限がない場合のオーバーレイ（中央）
    if (!recording.hasLocationPermission) {
      LocationPermissionOverlay(
        onRequestPermission = onRequestPermission,
        modifier = Modifier
          .align(Alignment.Center)
          .padding(PathlySpacing.xl),
      )
    }

    if (showRecordSheet) {
      TrackingScreenRecordSheet(
        screen = screen,
        layout = recordSheet,
        recording = recording,
        uiState = uiState,
        recordActions = recordTabActions(
          screen = screen,
          recording = recording,
          stopEdit = viewModel.stopEdit,
          todos = RecordSheetTodos(
            unresolvedCount = unresolvedCount,
            onResolveNames = viewModel.stopEdit::resolveNames,
            sameFacilityPendingCount = sameFacilityPending.size,
            onOpenSameFacility = viewModel.stopEdit::openSameFacilityDialog,
          ),
          registeredPlaces = registeredPlaces,
          onStartTracking = {
            viewModel.recording.start()
            planLinkPromptViewModel.onTrackingStarted()
          },
          onDeleteStop = ::deleteStopWithUndo,
        ),
        overlayState = overlayState,
        trackActions = TrackTabActions(
          onToggle = trackOverlayViewModel::toggle,
          onFocus = trackOverlayViewModel::focus,
          onClearAll = trackOverlayViewModel::clearAll,
          onResearch = ::searchTracksInView,
        ),
        planOverlay = planOverlay,
        onTogglePlan = planOverlayViewModel::toggle,
        onSelectTab = { tab ->
          if (tab == TrackingSheetTab.TRACKS) searchTracksInView()
          screen.selectSheetTab(tab, currentSheetHeight)
        },
      )
    }

    TrackingScreenPlaceSheet(screen, viewModel.placeEdit, recording.isTracking, snackbarHostState, onOpenTrack)
    TrackingScreenDurationSheet(screen, viewModel.stopEdit)

    // 保存（確定）中は画面全体を覆う。終わっていないのに終わったように見せない（→ adr/0021）。
    if (recording.isFinalizing) {
      FinalizingOverlay()
    }

    // スナックバー（結果の一言・削除の取り消し。最前面）。シート・オーバーレイの上に出す。
    SwipeDismissSnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding(),
    )

    TrackingScreenManualStopSheet(screen, viewModel.manualStop, viewModel.placeEdit, liveStop = uiState.currentStop)

    TrackingScreenSearchWindow(
      screen = screen,
      mapSearch = viewModel.mapSearch,
      regionMarkers = viewModel.regionMarkers,
      regionMarkersState = regionMarkers,
      onFetchPlace = viewModel.placeEdit::fetchPlaceResult,
      regionChips = regionChips,
    )
  }

  TrackingScreenDialogs(
    screen = screen,
    recording = recording,
    uiState = uiState,
    stopEdit = viewModel.stopEdit,
    placeEdit = viewModel.placeEdit,
    onRenameTrack = viewModel::renameTrack,
    onStopConfirmed = {
      recording.currentTrackId?.let(planCompletePromptViewModel::onTrackingStopped)
      viewModel.recording.stop()
    },
  )
}

/**
 * 画面の状態を、記録の開始・停止・地図の操作・重ねたものに合わせる（記録のタブに戻す・地図を寄せる・「履歴」のタブで探す）と、
 * 出ているものを 1 つずつ閉じるシステムバック。
 */
@Composable
private fun TrackingScreenEffects(
  screen: TrackingScreenState,
  isTracking: Boolean,
  showRecordSheet: Boolean,
  overlayState: TrackOverlayState,
  trackOverlayViewModel: TrackOverlayViewModel,
  planOverlayViewModel: PlanOverlayViewModel,
) {
  LaunchedEffect(isTracking) { screen.onTrackingChanged(isTracking) }
  // 一覧の「この経路の全体を見る」。
  TrackFocusEffect(
    focusRequest = overlayState.focusRequest,
    selected = overlayState.selected,
    onFit = { screen.fitTo(it.toLatLngBounds()) },
    onConsume = trackOverlayViewModel::consumeFocus,
  )
  // 手で重ねた計画: その計画の場所が全部入るように寄せる（場所が 1 つならそこへ寄せる）。
  val planFitRequest by planOverlayViewModel.fitRequest.collectAsStateWithLifecycle()
  LaunchedEffect(planFitRequest) {
    val places = planFitRequest ?: return@LaunchedEffect
    if (places.size == 1) {
      screen.focusOn(LatLng(places[0].latitude, places[0].longitude))
    } else {
      screen.fitTo(LatLngBounds.builder().apply { places.forEach { include(LatLng(it.latitude, it.longitude)) } }.build())
    }
    planOverlayViewModel.consumeFit()
  }
  // 「履歴」のタブでまだ探していなければ（地図の準備前に開いた・画面が作り直されてタブだけ戻った）、地図の準備を待って探す。
  LaunchedEffect(screen.sheetTab, overlayState.hasSearched) {
    if (screen.sheetTab != TrackingSheetTab.TRACKS || overlayState.hasSearched) return@LaunchedEffect
    val bounds = snapshotFlow { screen.visibleGeoBounds() }.filterNotNull().first()
    trackOverlayViewModel.search(bounds)
  }
  // 地図を指で動かし始めたら、タブを行き来する間だけ上げていたシートは本来の高さに戻す。
  LaunchedEffect(screen.cameraPositionState) {
    val camera = screen.cameraPositionState
    snapshotFlow { camera.isMoving && camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE }
      .collect { byGesture ->
        if (byGesture) {
          screen.sheetHeightFloor = 0.dp
          // 場所を選ぶシートが出ていれば「このエリアで探す」を出す。
          screen.placePicker?.onMapMovedByGesture()
        }
      }
  }

  // システムバックは、画面（アプリ）を抜ける前に、出ているものを 1 つずつ閉じる: 立ち寄りを足すシート → 地図で指すモード。
  // （場所シートは自分でバックを受ける。）
  BackHandler(enabled = screen.manualTarget == null && screen.manualMode) { screen.manualMode = false }
  BackHandler(enabled = screen.manualTarget != null) { screen.manualTarget = null }
  // 履歴・計画のタブのバックは、画面を抜ける前に記録のタブに戻す（記録のシートが出ているときだけ）。
  BackHandler(enabled = showRecordSheet && screen.sheetTab != TrackingSheetTab.RECORD) { screen.sheetTab = TrackingSheetTab.RECORD }
  // 滞在時間の編集中のバックは、画面を抜けるのではなく編集をやめる。
  BackHandler(enabled = screen.durationEditStop != null) { screen.durationEditStop = null }
}
