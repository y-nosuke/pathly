package com.pathly.presentation.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.LatLng
import com.pathly.R
import com.pathly.domain.model.GpsPoint
import com.pathly.domain.model.GpsTrack
import com.pathly.domain.model.Stop
import com.pathly.domain.model.WishlistFlag
import com.pathly.presentation.common.CloseInfoWindowWithSheet
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.MapControls
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.SameFacilityDialog
import com.pathly.presentation.common.SheetActionsBar
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetRestoreButtonInset
import com.pathly.presentation.common.SwipeDismissSnackbarHost
import com.pathly.presentation.common.UnsavedChangesDialog
import com.pathly.presentation.common.heightOf
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.common.rememberLocationPermitted
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.requestCurrentLatLng
import com.pathly.presentation.places.PLACE_SHEET_PEEK_FRACTION
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.places.PlaceEditUi
import com.pathly.presentation.places.PlaceNameDialog
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.stops.LiveStopActions
import com.pathly.presentation.stops.ManualStopHost
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.ManualStopUi
import com.pathly.presentation.stops.StopDurationSheet
import com.pathly.presentation.stops.StopReassignHost
import com.pathly.presentation.stops.isLive
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyShapes
import com.pathly.util.DateFormatters
import kotlinx.coroutines.launch

private val tuningSheetPeekHeight = 360.dp

/**
 * 経路詳細。地図を全面に出し、立ち寄りの一覧・場所シート・各モードのパネルを地図の上に重ねる。
 *
 * 引数は画面のまとまりごとに渡す（立ち寄りの操作 [stopActions]・再解析 [reanalysis]・同じ施設の確認待ち
 * [sameFacility]・地図の登録済みの場所 [mapPlaces]・場所の編集 [placeEdit]・立ち寄りの手での追加 [manualStop]）。
 *
 * @param currentStop 記録中に開いたときの「立ち寄り中（ライブ）」。地図にだけ出す（一覧・保存には出さない）。
 * @param addStopHereTarget 記録中に開いたときの「今ここを立ち寄り」の対象（現在地）。記録中の経路では、取れるまで
 *   ボタンを押せない状態で出す。記録が終わった経路ではボタンを出さない。
 * @param onRenameTrack 経路そのものの名前を保存する（空なら未命名に戻す。書き終えたら、書けたかを添えて onDone を呼ぶ）。
 *   名前は見出しのダイアログで決め、シートの下端の［保存］で呼ぶ（→ docs/designs/ui-direction.md の「操作の確定のしかた」）。
 * @param onToggleFavorite 経路のお気に入りの付け外し（上のバーの ⋮）。
 * @param onDeleteTrack この経路を消す（上のバーの ⋮）。確かめずに消す予定にし、取り消しはスナックバーで（呼ぶ側が画面を戻る）。
 * @param onOpenTrack 場所シートの訪問履歴から、その訪問のお出掛け（別の経路詳細）を開く。
 * @param mapContent 地図スロット。null（既定）は実マップ（GoogleMap）を描画する。テストは空スロット（{}）を渡し、
 *   GMS 依存の地図描画を避けてシート・オーバーレイだけを検証する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackDetailScreen(
  track: GpsTrack,
  onBackClick: () -> Unit,
  modifier: Modifier = Modifier,
  stops: List<Stop> = emptyList(),
  currentStop: Stop? = null,
  addStopHereTarget: ManualStopTarget? = null,
  unresolvedCount: Int = 0,
  message: String? = null,
  onMessageShown: () -> Unit = {},
  onRenameTrack: (name: String, onDone: (saved: Boolean) -> Unit) -> Unit = { _, onDone -> onDone(true) },
  onToggleFavorite: () -> Unit = {},
  onDeleteTrack: () -> Unit = {},
  stopActions: TrackStopActions = TrackStopActions(),
  reanalysis: StopReanalysis = StopReanalysis(),
  sameFacility: SameFacilityReview = SameFacilityReview(),
  mapPlaces: MapRegisteredPlaces = MapRegisteredPlaces(),
  placeEdit: PlaceEditUi = PlaceEditUi.None,
  manualStop: ManualStopUi = ManualStopUi.None,
  onOpenTrack: (trackId: Long) -> Unit = {},
  mapContent: (@Composable () -> Unit)? = null,
) {
  val state = rememberTrackDetailScreenState()
  // 場所シートの開き具合。地図の下パディングを合わせて、選んだ地点が裏に来ないようにする。
  val placeSheetState = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION)
  // 期間編集シートの開き具合。本体シートを畳んでいても開いた状態で出したいので別に持つ。
  val durationSheetState = rememberFloatingSheetState(peekFraction = 0.5f)
  // --- 自前フローティングシートの開閉（地図の上に重ねる。標準ボトムシートは使わない）---
  // 3段階: 隠す（全画面地図）/ ハーフ（地図＋一覧を同時に）/ フル（一覧を大きく、地図は上に少し覗く）。
  // つまみ／上部のドラッグでシートだけを開閉し、一覧（LazyColumn）は独立してスクロールする。
  val sheetState = rememberFloatingSheetState(peekFraction = 0.45f, fullFraction = 0.92f)
  // マーカーの吹き出し。シートと同時に出るので、シート側から一緒に閉じられるよう画面で持つ。
  val infoWindow = rememberMapInfoWindowState()
  // 画面高は LocalWindowInfo から取る（Configuration.screenHeightDp は非推奨で、
  // 分割画面などコンテナ実サイズと食い違う）。containerSize は px なので dp に直す。
  val screenHeightDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
  // 位置情報の許可があるときだけ、地図に現在地を出し、右下に現在地ボタンを置く（この画面からは許可を求めない）。
  val hasLocationPermission = rememberLocationPermitted()

  // 手動追加・期間の編集で区間を選ぶ軌跡の点。記録中は点が増え続けるので、選び始めた時点の点で固定する
  // （そのまま渡すと、位置の更新で経路を読み直すたびに選んでいた区間が初めの位置へ戻る）。
  val editPoints = remember(state.manualMode, state.manualPick, state.durationEditStop) { track.smoothedPoints }

  // ---- 名前は［保存］で確定する。保存していない名前があるまま戻るときは聞く ----
  // 保存して見出しの名前が入ったら（ほかの画面で同じ名前に直したときも）、手元の名前は消す。
  LaunchedEffect(track.name) {
    if (state.nameEdit != null && !state.hasNameChange(track)) state.nameEdit = null
  }
  val hasNameChange = state.hasNameChange(track)
  var askingLeave by remember { mutableStateOf(false) }
  // 「保存して戻る」で書いている間。書き終えたら戻るので、その間のバックは受け流す（聞き直さない・先に抜けて書けなくしない）。
  var savingToLeave by remember { mutableStateOf(false) }
  val requestBack: () -> Unit = {
    when {
      // 名前を書いている間（［保存］でも）は受け流す。書き終える前に抜けると ViewModel ごと止まり、名前が入らない。
      savingToLeave || state.isSavingName -> Unit

      hasNameChange -> askingLeave = true

      else -> onBackClick()
    }
  }
  // 先に登録するので、各モード・選択のバック（後から登録）が先に効く。画面を抜けるバックだけを受ける。
  BackHandler(enabled = hasNameChange || savingToLeave || state.isSavingName) { requestBack() }

  // 削除などで stops が変わったら、消えた ID を選択から外す。空になったら選択モードを抜ける。
  LaunchedEffect(stops) {
    val ids = stops.mapTo(HashSet()) { it.id }
    state.selectedStopIds.retainAll(ids)
    if (state.selectedStopIds.isEmpty()) state.selectionMode = false
  }
  // 選択モード中のシステムバックは、画面を抜けるのではなく選択を解除する。
  BackHandler(enabled = state.selectionMode) { state.clearSelection() }

  // 再解析の候補選択モード（候補があるあいだ）。地図にオレンジのピンで位置を見せ、
  // 地図の上に**高さ固定のオーバーレイ**で候補を出す（シートは畳んで地図を常に見せる）。
  val reanalyzeCandidates = reanalysis.candidates
  val candidateMode = reanalyzeCandidates?.isNotEmpty() == true
  val selectedCandidates = remember(reanalyzeCandidates) {
    mutableStateListOf<Int>().apply { reanalyzeCandidates?.let { addAll(it.indices) } }
  }
  // 候補モード中のシステムバックは、画面を抜けるのではなく候補選択をやめる。
  BackHandler(enabled = candidateMode) { reanalysis.onDismiss() }
  // 候補オーバーレイの高さ（画面の約42%）。地図はこの分だけ下を空けてピンを隠さない。
  val candidateOverlayHeight = screenHeightDp * 0.42f

  // 期間の編集中のシステムバックは、画面を抜けるのではなく編集をやめる。
  BackHandler(enabled = state.durationEditMode) { state.durationEditStop = null }
  // 補正の調整（開発版）のシステムバックは、画面を抜けるのではなく調整をやめる（入口は ⋮ の中で遠いため）。
  BackHandler(enabled = state.tuningMode) { state.tuningMode = false }
  // バックは2段階で戻す: 地点確定後は地点選択（マップ）に戻すだけ、地点選択中は追加モードを抜ける。
  // 「今ここ」から始めたときは地点選択を通っていないので、一度で抜ける（キャンセルと同じ）。
  BackHandler(enabled = state.manualMode) {
    if (state.manualPick != null) state.cancelManualPick() else state.exitManual()
  }

  // 立ち寄りの削除・統合は確認ダイアログを出さず即時実行し、スナックバーの「取り消す」で元に戻せる。
  // 場所そのものの削除（場所シート）も同じスナックバーで取り消せる（PlaceEditHost が出す）。
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val showStopUndo: (String) -> Unit = { text ->
    scope.launch {
      val result = snackbarHostState.showSnackbar(message = text, actionLabel = "取り消す", duration = SnackbarDuration.Short)
      if (result == SnackbarResult.ActionPerformed) stopActions.onUndo()
    }
  }
  val deleteWithUndo: (List<Long>) -> Unit = { ids ->
    if (ids.isNotEmpty()) {
      stopActions.onDelete(ids)
      showStopUndo("${ids.size}件を削除しました")
    }
  }
  val mergeWithUndo: (List<Long>) -> Unit = { ids ->
    if (ids.size >= 2) {
      stopActions.onMerge(ids)
      showStopUndo("${ids.size}件をまとめました")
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
        candidates = if (candidateMode) reanalyzeCandidates.orEmpty() else emptyList(),
        mapPlaces = mapPlaces,
        state = state,
        infoWindow = infoWindow,
        showMyLocation = hasLocationPermission,
        editPoints = editPoints,
        bottomPadding = mapBottomPadding(state, candidateMode, candidateOverlayHeight, sheetState, placeSheetState, durationSheetState),
        // 通常モードの立ち寄りピン: 一覧の該当行を強調＆スクロール＋「選び直し」を出す（記録画面と統一）。
        onStopSelected = { stop ->
          state.focusOnStop(stop)
          if (sheetState.detent == SheetDetent.HIDDEN) sheetState.settleTo(SheetDetent.PEEK)
          state.reassignTarget = stop
        },
      )
    }

    // 通常モード（補正の調整・再解析の候補・手動追加・期間の編集・場所シートのどれでもない）。
    val normalMode = !state.tuningMode && !candidateMode && !state.manualMode && !state.durationEditMode && state.placeSheetTarget == null

    // ---- 上: 戻る＋見出し・レイヤー・⋮（地図の画面の型 → docs/designs/ui-direction.md）----
    TrackDetailTopBar(
      track = state.displayTrack(track),
      mapPlaces = mapPlaces,
      tuningMode = state.tuningMode,
      canReanalyze = normalMode && !state.selectionMode,
      canTune = normalMode || state.tuningMode,
      onBack = requestBack,
      onRename = { state.renamingTrack = true },
      onToggleFavorite = onToggleFavorite,
      onDelete = onDeleteTrack,
      onReanalyze = reanalysis.onStart,
      onToggleTuning = { state.tuningMode = !state.tuningMode },
      onOpenDebugInfo = { state.debugInfoOpen = true },
      modifier = Modifier.align(Alignment.TopCenter),
    )

    // ---- 右下: 地図の操作（経路の全体を見る・現在地）。シートの上端に沿わせる。各モードの間と、
    // シートをフルに広げている間（地図がほぼ隠れ、操作が上のバーに重なる）は出さない ----
    if (normalMode && track.points.isNotEmpty() && sheetState.detent != SheetDetent.FULL) {
      TrackDetailMapControls(
        hasLocationPermission = hasLocationPermission,
        onFitTrack = state::fitTrack,
        onMyLocation = { latLng -> state.focusOn(latLng) },
        bottomInset = if (sheetState.detent == SheetDetent.HIDDEN) SheetRestoreButtonInset else sheetState.heightOf(sheetState.detent),
        modifier = Modifier.align(Alignment.BottomEnd),
      )
    }

    // ---- 通常モードのフローティングシート（つまみで開閉・一覧は独立スクロール）----
    if (normalMode) {
      StopListSheet(
        track = track,
        stops = stops,
        unresolvedCount = unresolvedCount,
        state = state,
        sheetState = sheetState,
        stopActions = stopActions,
        sameFacility = sameFacility,
        reanalysis = reanalysis,
        mapPlaces = mapPlaces,
        addStopHereTarget = addStopHereTarget,
        onDelete = deleteWithUndo,
        onMerge = mergeWithUndo,
        liveStop = currentStop,
        // 書いている間も［保存］の行は出したまま（「保存中…」）。
        showSave = hasNameChange || state.isSavingName,
        saving = state.isSavingName,
        // 保存しても画面に残り、書けたら「保存しました」を出す（計画・場所の詳細と同じ。書けなかったら失敗を知らせる）。
        onSave = {
          state.saveName(track, onRenameTrack) { saved ->
            if (saved) scope.launch { snackbarHostState.showSnackbar("保存しました", duration = SnackbarDuration.Short) }
          }
        },
      )
    }

    // ---- 補正の調整（デバッグ）: 地図の上に固定高さのパネルで出す ----
    if (state.tuningMode) {
      TuningPanel(track, state)
    }

    // 再解析の候補は、地図を常に見せたまま選べるよう下部の固定オーバーレイに出す。
    if (candidateMode) {
      CandidateOverlay(
        candidates = reanalyzeCandidates.orEmpty(),
        selectedIndices = selectedCandidates,
        height = candidateOverlayHeight,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .navigationBarsPadding(),
        onToggle = { index ->
          if (index in selectedCandidates) selectedCandidates.remove(index) else selectedCandidates.add(index)
        },
        onFocus = { candidate -> state.focusOn(LatLng(candidate.detected.latitude, candidate.detected.longitude)) },
        onConfirm = {
          val picked = selectedCandidates.sorted().mapNotNull { reanalyzeCandidates.getOrNull(it) }
          reanalysis.onAdd(picked)
        },
        onCancel = reanalysis.onDismiss,
      )
    }

    // 手動追加: 地点を指す前は案内、指したあとは入力＋区間調整のシートを出す。
    ManualAddPanels(editPoints, state, placeEdit, manualStop, infoWindow, liveStop = currentStop)

    // 期間の編集: 地図を見ながら滞在区間を調整する（手動追加と同じレンジUI）。
    state.durationEditStop?.let { stop ->
      val points = editPoints
      CloseInfoWindowWithSheet(infoWindow)
      StopDurationSheet(
        stop = stop,
        points = points,
        onConfirm = { arrivalIdx, departureIdx ->
          if (stop.isLive) {
            stopActions.onUpdateLiveArrival(points[arrivalIdx].timestamp)
          } else {
            stopActions.onUpdateDuration(stop.id, points[arrivalIdx].timestamp, points[departureIdx].timestamp)
          }
          state.durationEditStop = null
        },
        arrivalOnly = stop.isLive,
        onCancel = { state.durationEditStop = null },
        onRangeChange = { start, end -> state.durationRange = start to end },
        sheetState = durationSheetState,
        modifier = Modifier.align(Alignment.BottomCenter),
      )
    }

    // スナックバー（最前面）。シート/オーバーレイの上に出す。
    SwipeDismissSnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding(),
    )

    // 通常モードの地図タップで開く統一の「場所シート」。立ち寄り追加は手動追加モード（到着/出発の調整あり）に任せるため出さない。
    PlaceEditHost(
      placeEdit = placeEdit,
      target = state.placeSheetTarget,
      onDismiss = { state.placeSheetTarget = null },
      // 保存していない変更を聞いて「編集を続ける」なら、入れ替えずに元のシートに戻す。
      onRestoreTarget = { state.placeSheetTarget = it },
      modifier = Modifier.align(Alignment.BottomCenter),
      infoWindow = infoWindow,
      snackbarHostState = snackbarHostState,
      sheetState = placeSheetState,
      onOpenTrack = onOpenTrack,
    )
  }

  TrackDetailDialogs(
    track = track,
    stops = stops,
    state = state,
    stopActions = stopActions,
    reanalysis = reanalysis,
    sameFacility = sameFacility,
    placeEdit = placeEdit,
    manualStop = manualStop,
    infoWindow = infoWindow,
  )

  if (askingLeave) {
    UnsavedChangesDialog(
      message = "保存しないと、決めた名前は経路に入りません。",
      onSave = {
        askingLeave = false
        savingToLeave = true
        // 書き終えてから戻る（先に戻ると ViewModel ごと止まり、名前が入らない）。書けなかったら画面に残る
        // （失敗はスナックバーで知らせる。決めた名前は残るので、もう一度保存できる）。
        state.saveName(track, onRenameTrack) { saved ->
          savingToLeave = false
          if (saved) onBackClick()
        }
      },
      onDiscard = {
        askingLeave = false
        state.nameEdit = null
        onBackClick()
      },
      onDismiss = { askingLeave = false },
    )
  }

  // 「登録しました／登録済みです」などの一時メッセージは、削除の取り消しと同じ下部スナックバーで統一する。
  LaunchedEffect(message) {
    val text = message ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(text, duration = SnackbarDuration.Short)
    onMessageShown()
  }
}

/**
 * フォーカスがピンをシート/オーバーレイの裏に隠さないよう空ける、地図の下端の高さ。
 * 通常モードは現在の段（ハーフ/フル）の高さ分。ドラッグ中の逐次値ではなく確定値を使う。
 */
@Composable
private fun mapBottomPadding(
  state: TrackDetailScreenState,
  candidateMode: Boolean,
  candidateOverlayHeight: Dp,
  sheetState: FloatingSheetState,
  placeSheetState: FloatingSheetState,
  durationSheetState: FloatingSheetState,
): Dp = when {
  candidateMode -> candidateOverlayHeight

  state.manualMode && state.manualPick != null -> sheetState.heightOf(SheetDetent.PEEK)

  state.manualMode -> 96.dp

  state.durationEditMode -> durationSheetState.heightOf(durationSheetState.detent)

  state.tuningMode -> tuningSheetPeekHeight

  // 場所シートを開いている間は立ち寄り一覧を引っ込めるので、そちらの高さで空ける。
  state.placeSheetTarget != null -> placeSheetState.heightOf(placeSheetState.detent)

  else -> sheetState.heightOf(sheetState.detent)
}

/** 立ち寄りの一覧のシート（通常モード）。隠しているときは、下部中央に復帰ボタンが出る。 */
@Composable
private fun BoxScope.StopListSheet(
  track: GpsTrack,
  stops: List<Stop>,
  unresolvedCount: Int,
  state: TrackDetailScreenState,
  sheetState: FloatingSheetState,
  stopActions: TrackStopActions,
  sameFacility: SameFacilityReview,
  reanalysis: StopReanalysis,
  mapPlaces: MapRegisteredPlaces,
  addStopHereTarget: ManualStopTarget?,
  onDelete: (List<Long>) -> Unit,
  onMerge: (List<Long>) -> Unit,
  liveStop: Stop?,
  showSave: Boolean,
  onSave: () -> Unit,
  // 名前を書いている最中（［保存］を「保存中…」にして押せなくする）。
  saving: Boolean = false,
) {
  FloatingSheet(
    state = sheetState,
    modifier = Modifier.align(Alignment.BottomCenter),
    restoreLabel = "▲ 詳細を表示",
  ) {
    TrackDetailSheet(
      track = track,
      stops = stops,
      unresolvedCount = unresolvedCount,
      selectionMode = state.selectionMode,
      selectedStopIds = state.selectedStopIds,
      highlightedStopId = state.highlightedStopId,
      // 行きたいの状態は登録済みの場所の一覧（全場所・DB の変化で流れ直す）から引く。
      wishlistFlags = remember(mapPlaces.places) {
        mapPlaces.places.associate { it.placeId to WishlistFlag.of(it.isWishlisted, it.fulfilledWishCount) }
      },
      onToggleWishlist = { stopActions.onToggleWishlist(it.place.id) },
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
      onFocusStop = state::focusOnStop,
      onEditStop = { state.editingStop = it },
      onEditStopNote = { state.editingNoteStop = it },
      // 期間の編集・場所の選び直しは、対象を地図に出してから始める（地図を見ながら直せるように）。
      onEditStopDuration = {
        state.focusOnStop(it)
        state.durationEditStop = it
      },
      canEditDuration = track.smoothedPoints.size >= 2,
      onReassignStop = {
        state.focusOnStop(it)
        state.reassignTarget = it
      },
      onDeleteStop = { onDelete(listOf(it.id)) },
      onResolveNames = stopActions.onResolveNames,
      sameFacilityPendingCount = sameFacility.pending.size,
      onOpenSameFacility = sameFacility.onOpen,
      onManualAdd = state::startManual,
      // 記録中だけ。現在地を起点にした手動追加のシートを開く（地図で指すモードは通らない）。
      onAddStopHere = if (track.isActive) {
        { addStopHereTarget?.let(state::startManualAt) }
      } else {
        null
      },
      // 立ち寄り中は押せない（今いる立ち寄りを変えるのは、立ち寄り中の行の ⋮ から）。
      addStopHereEnabled = addStopHereTarget != null && liveStop == null,
      liveStop = liveStop,
      liveActions = LiveStopActions(
        onEditNote = { state.editingNoteStop = it },
        onEditName = { state.editingStop = it },
        onEditArrival = {
          state.focusOnStop(it)
          state.durationEditStop = it
        },
        // 場所の選び直しは「今ここを立ち寄り」と同じ候補のシートで（到着はそのまま、場所だけ変わる）。
        onReassign = { stop ->
          state.startManualAt(ManualStopTarget(stop.place.latitude, stop.place.longitude, ManualStopOrigin.CurrentLocation))
        },
        onDismiss = { stopActions.onDismissLive() },
      ),
      onEnterSelection = { stop ->
        state.selectionMode = true
        if (stop.id !in state.selectedStopIds) state.selectedStopIds.add(stop.id)
      },
      onToggleSelect = { stop ->
        if (stop.id in state.selectedStopIds) state.selectedStopIds.remove(stop.id) else state.selectedStopIds.add(stop.id)
      },
      onSelectAll = {
        val allSelected = state.selectedStopIds.size == stops.size
        state.selectedStopIds.clear()
        if (!allSelected) state.selectedStopIds.addAll(stops.map { it.id })
      },
      onCancelSelection = state::clearSelection,
      onDeleteSelected = {
        onDelete(state.selectedStopIds.toList())
        state.clearSelection()
      },
      onMergeSelected = {
        onMerge(state.selectedStopIds.toList())
        state.clearSelection()
      },
    )
    // 名前を決めたら、［保存］の行を下から出す（場所詳細と同じ。変更が無いうちは一覧に場所を回す）。
    SheetActionsBar(visible = showSave) {
      Button(onClick = onSave, enabled = !saving, modifier = Modifier.testTag("trackSave")) { Text(if (saving) "保存中…" else "保存") }
    }
  }
}

/** 補正の調整（デバッグ）のパネル。地図の上に固定高さで出す。 */
@Composable
private fun BoxScope.TuningPanel(track: GpsTrack, state: TrackDetailScreenState) {
  Surface(
    modifier = Modifier
      .align(Alignment.BottomCenter)
      .fillMaxWidth()
      .height(tuningSheetPeekHeight),
    shape = PathlyShapes.sheetTop,
    color = MaterialTheme.colorScheme.surface,
    shadowElevation = PathlyElevation.sheet,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState()),
    ) {
      TuningSheet(
        track = track,
        params = state.tuningParams,
        onParamsChange = { state.tuningParams = it },
      )
    }
  }
}

/**
 * 手動追加: 地点を指す前は案内（名前での検索もできる）、指したあとは入力＋区間調整のシートを出す。
 * 近くに既存の場所があるときの確認は、追加モードを抜けたあとに出るので [ManualStopHost] は常に置く。
 */
@Composable
private fun BoxScope.ManualAddPanels(
  // 到着・出発を選ぶ軌跡の点（選び始めた時点で固定したもの）。
  points: List<GpsPoint>,
  state: TrackDetailScreenState,
  placeEdit: PlaceEditUi,
  manualStop: ManualStopUi,
  infoWindow: MapInfoWindowState,
  liveStop: Stop?,
) {
  if (state.manualMode && state.manualPick == null) {
    ManualPickPrompt(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding(),
      onCancel = state::exitManual,
      onSearchPredictions = placeEdit::predictPlaces,
      onFetchPrediction = placeEdit::fetchPlaceResult,
      // 名前で選んだ施設は「その施設をタップした」のと同じ扱いにする（座標も施設のもの）。
      // 地図もそこへ寄せて、滞在区間をハイライトで確かめられるようにする。
      onPicked = { result ->
        state.pickManual(
          ManualStopTarget(
            latitude = result.latitude,
            longitude = result.longitude,
            origin = ManualStopOrigin.Poi(name = result.name, googlePlaceId = result.googlePlaceId),
          ),
        )
      },
    )
  }
  ManualStopHost(
    manualStop = manualStop,
    placeEdit = placeEdit,
    target = if (state.manualMode) state.manualPick else null,
    points = points,
    onAdded = state::exitManual,
    onCancel = state::cancelManualPick,
    onRangeChange = { start, end -> state.manualRange = start to end },
    modifier = Modifier.align(Alignment.BottomCenter),
    infoWindow = infoWindow,
    liveStop = liveStop,
  )
}

/** 経路詳細のダイアログ（同じ施設の確認待ち・名前・メモ・場所の選び直し・再解析の結果・GPS 詳細）。 */
@Composable
private fun TrackDetailDialogs(
  track: GpsTrack,
  stops: List<Stop>,
  state: TrackDetailScreenState,
  stopActions: TrackStopActions,
  reanalysis: StopReanalysis,
  sameFacility: SameFacilityReview,
  placeEdit: PlaceEditUi,
  manualStop: ManualStopUi,
  infoWindow: MapInfoWindowState,
) {
  SameFacilityReviewDialog(
    sameFacility = sameFacility,
    stops = stops,
    placeEdit = placeEdit,
    onPickAnother = { placeId -> state.placeSheetTarget = PlaceSheetTarget.Existing(placeId, openLinkPicker = true) },
  )

  if (state.renamingTrack) {
    RenameTrackDialog(
      initialName = state.trackName(track),
      defaultName = DateFormatters.date(track.startTime),
      // 名前は経路詳細の［保存］で確定する。ダイアログは決めるだけ。
      confirmLabel = "決める",
      onDismiss = { state.renamingTrack = false },
      onConfirm = { name ->
        // 書いている間に決めた名前は受け付けない（書き終えると、保存した名前が入って消えてしまう）。
        if (!state.isSavingName) state.nameEdit = name
        state.renamingTrack = false
      },
    )
  }

  state.editingStop?.let { stop ->
    PlaceNameDialog(
      place = stop.place,
      onDismiss = { state.editingStop = null },
      onConfirm = { name ->
        stopActions.onEditPlaceName(stop.place.id, name)
        state.editingStop = null
      },
    )
  }

  state.editingNoteStop?.let { stop ->
    StopNoteDialog(
      stop = stop,
      onDismiss = { state.editingNoteStop = null },
      onConfirm = { note ->
        if (stop.isLive) stopActions.onEditLiveNote(note) else stopActions.onEditNote(stop.id, note)
        state.editingNoteStop = null
      },
    )
  }

  StopReassignHost(
    stop = state.reassignTarget,
    manualStop = manualStop,
    placeEdit = placeEdit,
    onDismiss = { state.reassignTarget = null },
    infoWindow = infoWindow,
  )

  // 候補ゼロのときだけダイアログで知らせる（候補があればシート＋地図で選ばせる）。
  if (reanalysis.candidates?.isEmpty() == true) {
    AlertDialog(
      onDismissRequest = reanalysis.onDismiss,
      title = { Text("再解析") },
      text = { Text("一覧に無い立ち寄りは見つかりませんでした。") },
      confirmButton = { TextButton(onClick = reanalysis.onDismiss) { Text("閉じる") } },
    )
  }

  if (state.debugInfoOpen) {
    GpsDebugDialog(points = track.points, onDismiss = { state.debugInfoOpen = false })
  }
}

/**
 * 右下の地図の操作: 経路の全体を見る（開いたときの見え方に戻す）と、現在地（許可があるときだけ）。
 * 現在地は一度だけ取って寄せる（記録画面のように追従はしない）。
 */
@Composable
private fun TrackDetailMapControls(
  hasLocationPermission: Boolean,
  onFitTrack: () -> Unit,
  onMyLocation: (LatLng) -> Unit,
  bottomInset: Dp,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  MapControls(bottomInset = bottomInset, modifier = modifier) {
    MapRoundButton(icon = R.drawable.ic_fit, contentDescription = "経路の全体を見る", onClick = onFitTrack)
    if (hasLocationPermission) {
      MapRoundButton(
        icon = R.drawable.ic_my_location,
        contentDescription = "現在地へ移動",
        onClick = { requestCurrentLatLng(context, onMyLocation) },
      )
    }
  }
}
