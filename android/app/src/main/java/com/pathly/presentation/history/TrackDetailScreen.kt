package com.pathly.presentation.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.Coordinate
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SwipeDismissSnackbarHost
import com.pathly.presentation.common.mapControlsInset
import com.pathly.presentation.common.mapPaddingAboveFloatingToolbar
import com.pathly.presentation.common.rememberLocationPermitted
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.toGeoBounds
import com.pathly.presentation.history.photos.PhotoAddRequest
import com.pathly.presentation.history.photos.TrackPhotosUi
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.places.PlaceEditUi
import com.pathly.presentation.stops.AddStopToolbar
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.ManualStopUi
import kotlin.uuid.Uuid

/**
 * 経路詳細。地図を全面に出し、立ち寄りの一覧・場所シート・各モードのパネルを地図の上に重ねる。
 *
 * 引数は画面のまとまりごとに渡す（立ち寄りの操作 [stopActions]・再解析 [reanalysis]・同じ施設の確認待ち
 * [sameFacility]・地図の登録済みの場所 [mapPlaces]・場所の編集 [placeEdit]・立ち寄りの手での追加 [manualStop]）。
 *
 * @param currentStop 記録中に開いたときの「立ち寄り中（ライブ）」。地図にだけ出す（一覧・保存には出さない）。
 * @param addStopHereTarget 記録中に開いたときの「今ここを立ち寄り」の対象（現在地）。記録中の経路では、取れるまで
 *   ボタンを押せない状態で出す。記録が終わった経路ではボタンを出さない。
 * @param track 下書きを当てた経路（見出しの名前・ハートは保存していない値）。
 * @param stops 下書きを当てた立ち寄り。
 * @param onRenameTrack 経路そのものの名前を決める（空なら未命名に戻す）。下書きに溜まり、シートの下端の［保存］で入る
 *   （→ docs/designs/ui-direction.md の「操作の確定のしかた」・adr/0081）。
 * @param onToggleFavorite 経路のお気に入りの付け外し（上のバーのハート。下書きに溜まる）。
 * @param edit 経路への編集の下書き（↶ ↷・［保存］・戻るときに聞く）。
 * @param onDeleteTrack この経路を消す（上のバーの ⋮）。確かめずに消す予定にし、取り消しはスナックバーで（呼ぶ側が画面を戻る）。
 * @param onOpenTrack 場所シートの訪問履歴から、その訪問のお出掛け（別の経路詳細）を開く。
 * @param onOpenPlan 場所シートの「この場所を入れた計画」から、その計画の詳細を開く。
 * @param mapContent 地図スロット。null（既定）は実マップ（GoogleMap）を描画する。テストは空スロット（{}）を渡し、
 *   GMS 依存の地図描画を避けてシート・オーバーレイだけを検証する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackDetailScreen(
  track: TrackView,
  onBackClick: () -> Unit,
  modifier: Modifier = Modifier,
  stops: List<StopView> = emptyList(),
  currentStop: StopView? = null,
  addStopHereTarget: ManualStopTarget? = null,
  unresolvedCount: Int = 0,
  message: String? = null,
  onMessageShown: () -> Unit = {},
  onRenameTrack: (name: String) -> Unit = {},
  onToggleFavorite: () -> Unit = {},
  onDeleteTrack: () -> Unit = {},
  edit: TrackEditUi = TrackEditUi(),
  stopActions: TrackStopActions = TrackStopActions(),
  reanalysis: StopReanalysis = StopReanalysis(),
  sameFacility: SameFacilityReview = SameFacilityReview(),
  mapPlaces: MapRegisteredPlaces = MapRegisteredPlaces(),
  placeEdit: PlaceEditUi = PlaceEditUi.None,
  manualStop: ManualStopUi = ManualStopUi.None,
  onOpenTrack: (trackId: Uuid) -> Unit = {},
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit = { _, _ -> },
  mapContent: (@Composable () -> Unit)? = null,
  stopWeather: Map<Uuid, StopWeatherState> = emptyMap(),
  photos: TrackPhotosUi = TrackPhotosUi(),
) {
  val state = rememberTrackDetailScreenState()
  val sheets = rememberTrackDetailSheets()
  // マーカーの吹き出し。シートと同時に出るので、シート側から一緒に閉じられるよう画面で持つ。
  // 吹き出しのバックは、ここで先に登録する（下の各モードのバックが先に効く）。
  val infoWindow = rememberMapInfoWindowState()
  // 画面高は LocalWindowInfo から取る（Configuration.screenHeightDp は非推奨で、
  // 分割画面などコンテナ実サイズと食い違う）。containerSize は px なので dp に直す。
  val screenHeightDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
  // 位置情報の許可があるときだけ、地図に現在地を出し、右下に現在地ボタンを置く（この画面からは許可を求めない）。
  val hasLocationPermission = rememberLocationPermitted()
  val scope = rememberCoroutineScope()

  // 手動追加・期間の編集で区間を選ぶ軌跡の点。記録中は点が増え続けるので、選び始めた時点の点で固定する
  // （そのまま渡すと、位置の更新で経路を読み直すたびに選んでいた区間が初めの位置へ戻る）。
  val editPoints = remember(state.manualMode, state.manualPick, state.durationEditStop) { track.smoothedPoints }

  // 再解析の候補選択モード（候補があるあいだ）。地図にオレンジのピンで位置を見せ、
  // 地図の上に**高さ固定のオーバーレイ**で候補を出す（シートは畳んで地図を常に見せる）。
  val candidateMode = reanalysis.candidates?.isNotEmpty() == true
  // 候補オーバーレイの高さ（画面の約42%）。地図はこの分だけ下を空けてピンを隠さない。
  val candidateOverlayHeight = screenHeightDp * 0.42f

  TrackDetailBackHandlers(edit, state, candidateMode, reanalysis, onBackClick)

  // 削除などで stops が変わったら、消えた ID を選択から外す。空になったら選択モードを抜ける。
  LaunchedEffect(stops) {
    val ids = stops.mapTo(HashSet()) { it.id }
    state.selectedStopIds.retainAll(ids)
    if (state.selectedStopIds.isEmpty()) state.selectionMode = false
  }

  // 通常モード（補正の調整・再解析の候補・手動追加・期間の編集・場所シートのどれでもない）。
  val normalMode = !state.tuningMode && !candidateMode && !state.manualMode && !state.durationEditMode && state.placeSheetTarget == null
  // 立ち寄りを手で足す浮かぶツールバー（右下の操作と同じく、各モード・選択中・シートをフルに広げている間は出さない）。
  // 「地図で指す」は軌跡から到着/出発を決めるので点が 2 つ以上要る。「今ここ」は記録中の経路だけ。
  val canPick = track.points.size >= 2
  val showAddStopToolbar = normalMode && !state.selectionMode && sheets.list.detent != SheetDetent.FULL && (canPick || track.isActive)

  // 地図のカメラ。場所を選ぶシートの「このエリアで探す」が、映っている範囲と中心を読む。
  val cameraPositionState = rememberCameraPositionState()
  val searchPickerArea: () -> Unit = {
    val picker = state.placePicker
    val area = cameraPositionState.projection?.visibleRegion?.latLngBounds?.toGeoBounds()
    if (picker != null && area != null) {
      val center = cameraPositionState.position.target
      picker.searchArea(area, Coordinate(center.latitude, center.longitude))
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
    // ---- 地図（全面／edge-to-edge。シートは地図の上に重ねる）----
    if (track.points.isEmpty()) {
      NoGpsDataMessage()
    } else if (mapContent != null) {
      mapContent()
    } else {
      TrackDetailMapLayer(
        track = track,
        stops = stops,
        currentStop = currentStop,
        candidates = if (candidateMode) reanalysis.candidates.orEmpty() else emptyList(),
        mapPlaces = mapPlaces,
        state = state,
        infoWindow = infoWindow,
        showMyLocation = hasLocationPermission,
        cameraPositionState = cameraPositionState,
        editPoints = editPoints,
        // 浮かぶツールバーが出ている間は、Google のロゴがその上に来るよう空ける。
        bottomPadding = if (showAddStopToolbar) {
          sheets.list.mapPaddingAboveFloatingToolbar()
        } else {
          state.mapBottomPadding(candidateMode, candidateOverlayHeight, sheets)
        },
        // 通常モードの立ち寄りピン: 一覧の該当行を強調する。「場所を選び直す」は吹き出しから（記録画面と統一）。
        onStopSelected = state::highlightStop,
        onStopReassign = if (state.selectionMode) null else state::reassign,
        photos = if (photos.showOnMap) photos.photos else emptyList(),
        onPinPhotosSelected = { pinPhotos -> state.openPinPhotos(pinPhotos.map { it.id }) },
      )
    }

    // ---- 上: 戻る＋見出し・レイヤー・⋮（地図の画面の型 → docs/designs/ui-direction.md）----
    TrackDetailTopBar(
      track = track,
      mapPlaces = mapPlaces,
      showPhotos = photos.showOnMap,
      onToggleShowPhotos = photos.onToggleShowOnMap,
      tuningMode = state.tuningMode,
      canReanalyze = normalMode && !state.selectionMode,
      canTune = normalMode || state.tuningMode,
      onBack = { state.requestBack(edit, onBackClick) },
      onRename = { state.renamingTrack = true },
      onToggleFavorite = onToggleFavorite,
      onDelete = onDeleteTrack,
      onReanalyze = reanalysis.onStart,
      onToggleTuning = { state.tuningMode = !state.tuningMode },
      onAddPhoto = { state.addingPhotos = PhotoAddRequest(stopId = null) },
      onOpenDebugInfo = { state.debugInfoOpen = true },
      modifier = Modifier.align(Alignment.TopCenter),
    )

    // ---- 右下: 地図の操作（経路の全体を見る・現在地）。シートの上端に沿わせる。各モードの間と、
    // シートをフルに広げている間（地図がほぼ隠れ、操作が上のバーに重なる）は出さない ----
    if (normalMode && track.points.isNotEmpty() && sheets.list.detent != SheetDetent.FULL) {
      TrackDetailMapControls(
        hasLocationPermission = hasLocationPermission,
        onFitTrack = state::fitTrack,
        onMyLocation = { latLng -> state.focusOn(latLng) },
        bottomInset = sheets.list.mapControlsInset(),
        modifier = Modifier.align(Alignment.BottomEnd),
      )
    }

    // ---- 右下の操作と同じ行の左: 立ち寄りを手で足す脇役の操作（記録画面と同じ浮かぶツールバー → adr/0078）。
    // 到着/出発はその時点の軌跡から仮置きする。記録中も使える（末尾が伸びる分は確定時の軌跡で推定）。
    // 出すかは上の showAddStopToolbar ----
    if (showAddStopToolbar) {
      AddStopToolbar(
        // 現在地を起点にした手動追加のシートを開く（地図で指すモードは通らない）。
        onAddHere = if (track.isActive) {
          { addStopHereTarget?.let(state::startManualAt) }
        } else {
          null
        },
        // 現在地が取れるまでと、立ち寄り中は押せない（今いる立ち寄りを変えるのは、立ち寄り中の行の ⋮ から）。
        addHereEnabled = addStopHereTarget != null && currentStop == null,
        onMapPick = state::startManual,
        bottomInset = sheets.list.mapControlsInset(),
        modifier = Modifier.align(Alignment.BottomStart),
        mapPickEnabled = canPick,
      )
    }

    // ---- 通常モードのフローティングシート（つまみで開閉・一覧は独立スクロール）----
    if (normalMode) {
      StopListSheet(
        track = track,
        stops = stops,
        unresolvedCount = unresolvedCount,
        state = state,
        sheets = sheets,
        stopActions = stopActions,
        sameFacility = sameFacility,
        mapPlaces = mapPlaces,
        liveStop = currentStop,
        edit = edit,
        scope = scope,
        stopWeather = stopWeather,
        photos = photos,
      )
    }

    TrackDetailModePanels(
      track = track,
      editPoints = editPoints,
      state = state,
      sheets = sheets,
      reanalysis = reanalysis,
      candidateOverlayHeight = candidateOverlayHeight,
      stopActions = stopActions,
      placeEdit = placeEdit,
      manualStop = manualStop,
      infoWindow = infoWindow,
      liveStop = currentStop,
      onSearchPickerArea = searchPickerArea,
    )

    // 通常モードの地図タップで開く統一の「場所シート」。立ち寄り追加は手動追加モード（到着/出発の調整あり）に任せるため出さない。
    // 場所そのものの削除も、立ち寄りの削除と同じスナックバーで取り消せる（PlaceEditHost が出す）。
    PlaceEditHost(
      placeEdit = placeEdit,
      target = state.placeSheetTarget,
      onDismiss = { state.placeSheetTarget = null },
      // 保存していない変更を聞いて「編集を続ける」なら、入れ替えずに元のシートに戻す。
      onRestoreTarget = { state.placeSheetTarget = it },
      modifier = Modifier.align(Alignment.BottomCenter),
      infoWindow = infoWindow,
      snackbarHostState = state.snackbarHostState,
      sheetState = sheets.place,
      onOpenTrack = onOpenTrack,
      onOpenPlan = onOpenPlan,
      onAddStop = null,
      mainPlaceId = null,
      registerOptions = null,
    )

    // 写真の追加の一覧・拡大表示（全画面で重ねる）。
    TrackDetailPhotoOverlays(track = track, stops = stops, state = state, photos = photos)

    // スナックバー（最前面）。シート/オーバーレイの上に出す。
    SwipeDismissSnackbarHost(
      hostState = state.snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding()
        // 拡大表示では、下の「立ち寄りを変える」「外す」にかぶせない。
        .padding(bottom = if (state.viewingPhotoId != null) 64.dp else 0.dp),
    )
  }

  TrackDetailDialogs(
    track = track,
    stops = stops,
    state = state,
    stopActions = stopActions,
    onRenameTrack = onRenameTrack,
    reanalysis = reanalysis,
    sameFacility = sameFacility,
    placeEdit = placeEdit,
  )

  TrackDetailLeaveDialog(edit, state, onBackClick)

  TrackDetailPhotoEffects(track = track, state = state, photos = photos)

  // 「登録しました／登録済みです」などの一時メッセージは、削除の取り消しと同じ下部スナックバーで統一する。
  LaunchedEffect(message) {
    val text = message ?: return@LaunchedEffect
    state.snackbarHostState.showSnackbar(text, duration = SnackbarDuration.Short)
    onMessageShown()
  }
}
