package com.pathly.presentation.plans

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.query.PlanStatusRules
import com.pathly.domain.settings.MapSurface
import com.pathly.domain.shared.UndoToken
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SwipeDismissSnackbarHost
import com.pathly.presentation.common.rememberLocationPermitted
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.places.PlacesViewModel
import com.pathly.presentation.places.rememberSearchPick
import com.pathly.presentation.places.toRegisteredPlace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.uuid.Uuid

/** 計画の詳細（地図の型 → docs/specs/plans.md の「計画の詳細」）。計画が消えたら [onBack]。 */
@Composable
fun PlanDetailRoute(
  viewModel: PlanDetailViewModel,
  onBack: () -> Unit,
  onDeleted: (title: String, undoToken: UndoToken) -> Unit,
  /** 戻るときに変えた中身を下書きに残して離れた（戻った先で「変更を下書きに残しました［変更を捨てる］」を出す）。 */
  onDraftKept: (PlanDetailEvent.DraftKept) -> Unit,
  onOpenPlace: (placeId: Uuid) -> Unit,
  onOpenTrack: (trackId: Uuid) -> Unit,
  /** ⋮ の「変更の履歴」（保存済みの計画だけ）。 */
  onOpenHistory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val selectedDay by viewModel.selectedDay.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  // 画面が見えなくなったら（タブで移る・アプリを裏に回す・ほかの画面を開く）、変えた中身を黙って下書きに残す
  // （→ docs/specs/plans.md の「保存と下書き」）。画面を回すなどで作り直すだけのときは残さない（ViewModel は続く）。
  val activity = LocalActivity.current
  LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.shown() }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
    if (activity?.isChangingConfigurations != true) viewModel.keepDraftWhenHidden()
  }
  LaunchedEffect(viewModel) {
    viewModel.events.collect { event ->
      // スナックバーは出している間待つので、別に出す（待っている間に「画面を離れる」を取りこぼさないように）。
      when (event) {
        is PlanDetailEvent.Deleted -> onDeleted(event.title, event.undoToken)

        is PlanDetailEvent.DraftKept -> onDraftKept(event)

        PlanDetailEvent.Leave -> onBack()

        is PlanDetailEvent.Failed -> scope.launch { snackbarHostState.showSnackbar(event.message) }

        is PlanDetailEvent.Message -> scope.launch { snackbarHostState.showSnackbar(event.message) }

        // 中身の側で、足した日へシートを寄せる。
        is PlanDetailEvent.PlaceAdded -> Unit
      }
    }
  }
  // 保存した後に聞く条件に当たっていたときの「完了にしますか？」（→ docs/specs/plans.md の「完了にするか聞く」）。
  val completionPrompt by viewModel.status.completionPrompt.collectAsStateWithLifecycle()
  completionPrompt?.let { PlanCompleteDialog(prompt = it, onAnswer = viewModel.status::answerCompletion) }
  // 版を見る画面で「この版から編集する」を選んで戻ってきたときの一言。
  val pendingMessage by viewModel.history.pendingMessage.collectAsStateWithLifecycle()
  LaunchedEffect(pendingMessage) {
    val message = pendingMessage ?: return@LaunchedEffect
    viewModel.history.consumePendingMessage()
    scope.launch { snackbarHostState.showSnackbar(message) }
  }
  // ほかの画面にいる間のことを、戻ったときに出す一言: 場所を消した・まとめたので行を合わせた（→ docs/specs/plans.md の「計画で使っている場所」）・
  // 隠れたときに下書きに残せなかった（→ 同じく「保存と下書き」）。
  val returnMessage by viewModel.returnMessage.collectAsStateWithLifecycle()
  LaunchedEffect(returnMessage) {
    val message = returnMessage ?: return@LaunchedEffect
    viewModel.consumeReturnMessage()
    scope.launch { snackbarHostState.showSnackbar(message) }
  }
  when (val s = state) {
    PlanDetailState.Loading -> Box(modifier = modifier.fillMaxSize())

    PlanDetailState.Missing -> LaunchedEffect(Unit) { onBack() }

    is PlanDetailState.Loaded -> Box(modifier = modifier.fillMaxSize()) {
      PlanDetailContent(
        edit = s.edit,
        selectedDay = selectedDay,
        onSelectDay = viewModel::selectDay,
        onOpenPlace = onOpenPlace,
        onOpenTrack = onOpenTrack,
        onOpenHistory = onOpenHistory,
        viewModel = viewModel,
        snackbarHost = { SwipeDismissSnackbarHost(snackbarHostState, modifier = it) },
        onDismissSnackbar = { snackbarHostState.currentSnackbarData?.dismiss() },
      )
    }
  }
}

@Composable
private fun PlanDetailContent(
  edit: PlanEditState,
  selectedDay: Int?,
  onSelectDay: (Int?) -> Unit,
  onOpenPlace: (Uuid) -> Unit,
  onOpenTrack: (Uuid) -> Unit,
  onOpenHistory: () -> Unit,
  viewModel: PlanDetailViewModel,
  snackbarHost: @Composable (Modifier) -> Unit,
  onDismissSnackbar: () -> Unit,
) {
  val detail = edit.detail
  val plan = detail.plan
  val day = selectedDay?.takeIf { it in 1..plan.dayCount }
  // 地図から足す日: 選んでいる日（「すべて」なら最後の日）。日の終わりの「＋ 足す」からは、その日。
  val addDay = day ?: plan.dayCount
  val screen = rememberPlanDetailScreenState(initialRegisterDay = addDay)
  val days = remember(plan) { PlanDays(plan) }

  // 登録済みの場所（地図のレイヤー［≋］と「場所を足す」）。並べ替え・絞り込みは場所タブと共有する。
  val placesViewModel = hiltViewModel<PlacesViewModel>(key = "planPlaces")
  val placesState by placesViewModel.uiState.collectAsStateWithLifecycle()
  val showRegisteredPlaces by placesViewModel.showRegisteredPlaces(MapSurface.PLAN_DETAIL).collectAsStateWithLifecycle()
  val mapPlaceFilter by placesViewModel.mapPlaceFilter(MapSurface.PLAN_DETAIL).collectAsStateWithLifecycle()
  val inPlan = remember(detail) { detail.items.mapNotNull { it.place?.placeId }.toSet() }
  val registeredPlaces = MapRegisteredPlaces(
    // 計画に入っている場所は番号のマーカーで出ているので、重ねない。
    places = placesState.items.filter { it.place.id !in inPlan }.map { it.toRegisteredPlace() },
    shown = showRegisteredPlaces,
    onToggle = { placesViewModel.toggleShowRegisteredPlaces(MapSurface.PLAN_DETAIL) },
    filter = mapPlaceFilter,
    onFilterChange = { placesViewModel.setMapPlaceFilter(MapSurface.PLAN_DETAIL, it) },
  )

  // 計画と実績（結び付いた経路・行った・記録中の経路 → docs/specs/plans.md の「計画と実績」）。
  val actuals by viewModel.actuals.state.collectAsStateWithLifecycle()
  val liveTrack by viewModel.actuals.liveTrack.collectAsStateWithLifecycle()
  val showActualTracks by viewModel.actuals.showTracks.collectAsStateWithLifecycle()
  val actualLines by viewModel.actuals.lines.collectAsStateWithLifecycle()
  val actualStops by viewModel.actuals.stops.collectAsStateWithLifecycle()
  // 保存済みの計画の今の状態（→ docs/specs/plans.md の「計画の状態」）。
  val savedPlan by viewModel.status.savedPlan.collectAsStateWithLifecycle()
  // 日付が過ぎたのに経路が無い（保存済みの日付で見る。帯で完了・中止を選んでもらう）。
  val overdue = savedPlan?.let { PlanStatusRules.isOverdue(it, LocalDate.now()) } == true
  // 旅行中で完了の条件に当たっている（当たっている条件の一言。帯で完了にするかを選んでもらう）。
  val completionBanner by viewModel.status.completionBanner.collectAsStateWithLifecycle()
  val regionMarkers by viewModel.placeAdding.regionMarkers.state.collectAsStateWithLifecycle()
  val mapSearchMode by viewModel.placeAdding.mapSearchMode.collectAsStateWithLifecycle()
  val hasLocationPermission = rememberLocationPermitted()

  // 戻るは ViewModel に任せる: 保存していない変更があれば、聞かずに下書きに残してから戻る（戻った先で「変更を下書きに残しました［変更を捨てる］」
  // → docs/specs/plans.md の「保存と下書き」）。隠れたときに残した下書きがあるときも、同じく出して戻る。
  // 保存を書いている間の戻るは受け流す（書き終える前に抜けると ViewModel ごと止まり、保存が入らない → adr/0066）。
  val requestBack = { viewModel.back() }
  BackHandler(enabled = screen.dialog !is PlanDialog.Places && screen.dialog != PlanDialog.Tracks) { requestBack() }
  // 「地図で選ぶ」の間に戻るを押したら、選ぶのをやめて計画のシートを戻す（計画の一覧へは戻らない）。
  // 保存していない変更のときの戻る（上の BackHandler）より後に置き、こちらを先に効かせる。
  BackHandler(enabled = screen.showPickBanner) { screen.cancelPickOnMap() }

  // 地図に出すもの（選んだ日だけ、または全部）と、出ているものが全部入るように寄せる鍵（開いたとき・日を選び直したとき・行が増減したとき）。
  val shown = planMapShown(detail, day, showActualTracks, actuals, actualLines, liveTrack, actualStops, days)
  val fitKey = "$day:$showActualTracks:" + shown.items.joinToString(",") { "${it.place!!.placeId}" }
  PlanDetailCameraEffects(
    screen = screen,
    shown = shown,
    fitKey = fitKey,
    liveTrack = liveTrack,
    trackPointsOf = { id ->
      (if (liveTrack?.id == id) liveTrack?.smoothedPoints.orEmpty() else actualLines[id]?.flatten().orEmpty()).map { LatLng(it.latitude, it.longitude) }
    },
  )
  PlanSheetScrollEffects(screen, detail, day)
  // 新しく登録した場所を足したら、その日へシートを寄せる（足すのは登録が済んでから ViewModel が行う）。
  LaunchedEffect(viewModel) {
    viewModel.events.collect {
      if (it is PlanDetailEvent.PlaceAdded) {
        screen.scrollToDay = it.day
        // 「地図で選ぶ」で畳んでいたら、足した行が見えるようにハーフへ戻す。
        if (screen.sheetState.detent == SheetDetent.HIDDEN) screen.sheetState.settleTo(SheetDetent.PEEK)
      }
    }
  }
  // 地図に見えている登録済みの場所（番号のマーカー・レイヤーで出した場所）は、近接確認で確かめない。
  val visibleRegistered = registeredPlaces.visible
  LaunchedEffect(inPlan, visibleRegistered) {
    viewModel.placeAdding.setPlacesShownOnMap(inPlan + visibleRegistered.map { it.placeId })
  }
  // 「地図で選ぶ」の帯は、シートが畳み切ってから戻されたら消す（押した直後はまだ畳み切っていない）。
  LaunchedEffect(screen.pickOnMap) {
    if (!screen.pickOnMap) return@LaunchedEffect
    snapshotFlow { screen.sheetState.detent }.first { it == SheetDetent.HIDDEN }
    snapshotFlow { screen.sheetState.detent }.first { it != SheetDetent.HIDDEN }
    screen.stopPicking()
  }

  val openRegister: (PlaceSheetTarget) -> Unit = { screen.openRegister(it, addDay, onDismissSnackbar) }
  val refitRegion = rememberRegionRefit(screen, viewModel)
  val regionChips: @Composable () -> Unit = { PlanRegionChips(regionMarkers, viewModel, refitRegion) }
  // 検索で選んだ施設（地図の印を、未登録なら青いピン・登録済みならその場所の丸い印にする）。
  val searchResult = (screen.placeSheetTarget as? PlaceSheetTarget.NewSearchResult)?.result
  // 計画に入っている場所も引けるよう、全部の場所から探す（入っていれば番号の印があるので、地図では重ねて出さない）。
  val allPlaces = remember(placesState.items) { placesState.items.map { it.toRegisteredPlace() } }
  val searchPick = rememberSearchPick(searchResult, allPlaces, viewModel.placeAdding.placeEdit::registeredPlaceFor)

  Box(modifier = Modifier.fillMaxSize()) {
    PlanDetailMap(
      screen = screen,
      detail = detail,
      shown = shown,
      days = days,
      topInset = planTopInset(plan, hasDraft = edit.draftUpdatedAt != null, showPickBanner = screen.showPickBanner, overdue = overdue),
      bottomInset = screen.mapBottomPadding,
      hasLocationPermission = hasLocationPermission,
      registeredPlaces = registeredPlaces.visible,
      inPlan = inPlan,
      searchPick = searchPick,
      regionMarkers = regionMarkers.markers,
      onOpenRegister = openRegister,
      // 登録済みの場所を押すと、この計画に足すかを聞く。「＋ 足す」の「地図で選ぶ」の途中なら、その日に足す。
      onRegisteredPlaceClick = {
        screen.dialog = PlanDialog.AddFromMap(it.placeId, it.name ?: "この場所", screen.pendingAddDay ?: addDay)
        screen.stopPicking()
      },
      onRegionClick = refitRegion,
    )

    // 検索窓を開いている間は、上のバー（日のチップ・帯）を出さない（検索窓の「場所｜地域」と重なるため）。
    if (!screen.mapSearchOpen) {
      PlanDetailTopBar(
        screen = screen,
        edit = edit,
        day = day,
        savedPlan = savedPlan,
        overdue = overdue,
        completionBanner = completionBanner,
        registeredPlaces = registeredPlaces,
        linkedTrackCount = actuals.linked.size,
        showActualTracks = showActualTracks,
        cancelUndoOverlap = viewModel.status::cancelUndoOverlap,
        actions = PlanTopBarActions(
          onBack = requestBack,
          onSelectDay = onSelectDay,
          onToggleTracks = viewModel.actuals::toggleShowTracks,
          onSetStatus = viewModel.status::setStatus,
          onUndoStatus = viewModel.status::undoStatus,
          onOpenHistory = onOpenHistory,
          onDelete = viewModel::deletePlan,
        ),
        regionChips = regionChips,
        modifier = Modifier.align(Alignment.TopCenter),
      )
    }

    PlanDetailMapControls(screen, hasFitTarget = shown.hasFitTarget, hasLocationPermission = hasLocationPermission)

    // 登録のシートを出している間は、計画のシートを下げる（閉じれば戻る）。
    PlanDetailSheet(
      screen = screen,
      edit = edit,
      day = day,
      status = savedPlan?.status,
      actuals = actuals,
      liveTrack = liveTrack,
      actualStops = actualStops,
      showActualTracks = showActualTracks,
      days = days,
      viewModel = viewModel,
      onSelectDay = onSelectDay,
      navigation = PlanSheetNavigation(onOpenPlace = onOpenPlace, onOpenTrack = onOpenTrack),
    )

    // 新しく登録する場所のシート（場所タブ・記録画面と同じ登録のシートに、足す日と「登録して N日目に足す」を足す）。
    // 近くに登録済みの場所があれば、その場所を使うか新しく作るかを聞く（ADR-0009）。
    PlaceEditHost(
      placeEdit = viewModel.placeAdding.placeEdit,
      target = screen.placeSheetTarget,
      onDismiss = { screen.placeSheetTarget = null },
      // 登録済みの施設でも登録のシートのまま（その場所を足す）なので、お出掛けの行は出ない。
      onOpenTrack = {},
      modifier = Modifier.align(Alignment.BottomCenter),
      infoWindow = screen.infoWindow,
      sheetState = screen.placeSheetState,
      registerOptions = planRegisterOptions(plan, screen, onRegister = viewModel.placeAdding::prepareRegister),
      onRestoreTarget = { screen.placeSheetTarget = it },
    )

    PlanSnackbarHost(screen, snackbarHost)

    PlanDetailMapSearch(
      screen = screen,
      viewModel = viewModel,
      regionMarkers = regionMarkers,
      mapSearchMode = mapSearchMode,
      onOpenRegister = openRegister,
      regionChips = regionChips,
    )

    PlanDetailPickers(screen, edit, actuals.linkedTrackIds, viewModel, placesViewModel)
  }

  PlanDetailDialogs(screen, edit, viewModel)
}
