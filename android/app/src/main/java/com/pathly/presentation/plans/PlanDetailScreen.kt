package com.pathly.presentation.plans

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.R
import com.pathly.domain.model.GeoBounds
import com.pathly.domain.model.GpsTrack
import com.pathly.domain.model.MapSurface
import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanItem
import com.pathly.domain.model.PlanSlot
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusRules
import com.pathly.domain.shared.UndoToken
import com.pathly.presentation.common.ConfirmDialog
import com.pathly.presentation.common.DefaultMapLocation
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.MapBackTitle
import com.pathly.presentation.common.MapControls
import com.pathly.presentation.common.MapMarker
import com.pathly.presentation.common.MapNoticeBanner
import com.pathly.presentation.common.MapOverflowMenuButton
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.MapTopBar
import com.pathly.presentation.common.MapTopBarInset
import com.pathly.presentation.common.RegionBoundaries
import com.pathly.presentation.common.RegisteredPlaceMarkers
import com.pathly.presentation.common.RegisteredPlacesLayerButton
import com.pathly.presentation.common.SheetActionsBar
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetRestoreButtonInset
import com.pathly.presentation.common.SwipeDismissSnackbarHost
import com.pathly.presentation.common.boundaryMapColorScheme
import com.pathly.presentation.common.boundaryMapOptions
import com.pathly.presentation.common.heightOf
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.common.rememberLocationPermitted
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.rememberMarkerIconCache
import com.pathly.presentation.common.requestCurrentLatLng
import com.pathly.presentation.common.toGeoBounds
import com.pathly.presentation.common.toLatLngBounds
import com.pathly.presentation.places.PLACE_SHEET_PEEK_FRACTION
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.places.PlacePickerRoute
import com.pathly.presentation.places.PlaceRegisterOptions
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.places.PlacesViewModel
import com.pathly.presentation.places.SearchPickMarker
import com.pathly.presentation.places.rememberSearchPick
import com.pathly.presentation.places.toRegisteredPlace
import com.pathly.presentation.tracking.RegionMarker
import com.pathly.presentation.tracking.RegionMarkerBadge
import com.pathly.presentation.tracking.RegionMarkerChips
import com.pathly.presentation.tracking.TrackingMapSearch
import com.pathly.presentation.tracking.VISIBLE_REGION_CHIPS
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.ui.theme.PathlySpacing
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId

/** 計画の詳細（地図の型 → docs/specs/plans.md の「計画の詳細」）。計画が消えたら [onBack]。 */
@Composable
fun PlanDetailRoute(
  viewModel: PlanDetailViewModel,
  onBack: () -> Unit,
  onDeleted: (title: String, undoToken: UndoToken) -> Unit,
  onOpenPlace: (placeId: Long) -> Unit,
  onOpenTrack: (trackId: Long) -> Unit,
  /** ⋮ の「変更の履歴」（保存済みの計画だけ）。 */
  onOpenHistory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val selectedDay by viewModel.selectedDay.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  LaunchedEffect(viewModel) {
    viewModel.events.collect { event ->
      // スナックバーは出している間待つので、別に出す（待っている間に「画面を離れる」を取りこぼさないように）。
      when (event) {
        is PlanDetailEvent.Deleted -> onDeleted(event.title, event.undoToken)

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
  when (val s = state) {
    PlanDetailState.Loading -> Box(modifier = modifier.fillMaxSize())

    PlanDetailState.Missing -> LaunchedEffect(Unit) { onBack() }

    is PlanDetailState.Loaded -> Box(modifier = modifier.fillMaxSize()) {
      PlanDetailContent(
        edit = s.edit,
        selectedDay = selectedDay,
        onSelectDay = viewModel::selectDay,
        onBack = onBack,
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

/** 開いているダイアログ。 */
private sealed interface PlanDialog {
  data object Title : PlanDialog
  data object Dates : PlanDialog

  /** 登録済みの場所から選んで [day] 日目に足す。 */
  data class Places(val day: Int) : PlanDialog
  data object Tracks : PlanDialog

  /** 予定の行を [day] 日目に足す。 */
  data class NewMemo(val day: Int) : PlanDialog
  data object Leave : PlanDialog
  data object DiscardDraft : PlanDialog
  data class EditItem(val itemId: Long) : PlanDialog
  data class MoveDay(val itemId: Long) : PlanDialog

  /** 地図の登録済みの場所を [day] 日目に足すか聞く。 */
  data class AddFromMap(val placeId: Long, val name: String, val day: Int) : PlanDialog
}

@Composable
private fun PlanDetailContent(
  edit: PlanEditState,
  selectedDay: Int?,
  onSelectDay: (Int?) -> Unit,
  onBack: () -> Unit,
  onOpenPlace: (Long) -> Unit,
  onOpenTrack: (Long) -> Unit,
  onOpenHistory: () -> Unit,
  viewModel: PlanDetailViewModel,
  snackbarHost: @Composable (Modifier) -> Unit,
  onDismissSnackbar: () -> Unit,
) {
  val detail = edit.detail
  val plan = detail.plan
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

  var dialog by remember { mutableStateOf<PlanDialog?>(null) }
  // 保存していない変更があれば、戻る前に保存・下書き・破棄を聞く。
  // 保存を書いている間の戻るは受け流す（書き終える前に抜けると ViewModel ごと止まり、保存が入らない → adr/0066）。
  val requestBack = {
    when {
      edit.isSaving -> Unit
      edit.hasUnsavedChanges -> dialog = PlanDialog.Leave
      else -> onBack()
    }
  }
  BackHandler(enabled = (edit.isSaving || edit.hasUnsavedChanges) && dialog !is PlanDialog.Places && dialog != PlanDialog.Tracks) { requestBack() }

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

  // 新しく登録する場所（地図のタップ・POI・検索で選んだ施設）。出している間は計画のシートを下げて登録のシートを出す。
  var placeSheetTarget by remember { mutableStateOf<PlaceSheetTarget?>(null) }
  // 地図の上の検索窓（記録画面と同じ。施設の登録と地域への移動）を開いているか・開いたときに映っていた範囲。
  var mapSearchOpen by remember { mutableStateOf(false) }
  var mapSearchBias by remember { mutableStateOf<GeoBounds?>(null) }
  // 「地図で選ぶ」の案内の帯を出しているか（地図をタップするか、計画のシートを戻せば消える）。
  var pickOnMap by remember { mutableStateOf(false) }
  val regionMarkers by viewModel.placeAdding.regionMarkers.state.collectAsStateWithLifecycle()
  val mapSearchMode by viewModel.placeAdding.mapSearchMode.collectAsStateWithLifecycle()

  val sheetState = rememberFloatingSheetState()
  val placeSheetState = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION)
  val sheetListState = rememberLazyListState()
  // シートの下端の操作の行の高さ（しまっている間は 0）。スナックバーをその上に出すため。
  var actionsBarHeight by remember { mutableStateOf(0.dp) }
  // 地図の下の余白は、いま出ているシート（登録のシートか計画のシート）に合わせる。
  val activeSheet = if (placeSheetTarget != null) placeSheetState else sheetState
  val mapBottomPadding = activeSheet.heightOf(activeSheet.detent)
  val cameraPositionState = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(DefaultMapLocation, 11f) }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val density = LocalDensity.current
  val hasLocationPermission = rememberLocationPermitted()
  val infoWindow = rememberMapInfoWindowState()
  var mapLoaded by remember { mutableStateOf(false) }
  val draftUpdatedAt = edit.draftUpdatedAt
  // 日のチップの行・下書きの帯の分だけ、地図の上の余白を足す（マーカーが隠れないように）。
  val showPickBanner = pickOnMap && placeSheetTarget == null
  val topInset = MapTopBarInset + (if (plan.isDayTrip) 0.dp else DayChipRowHeight) +
    (if (draftUpdatedAt != null) DraftBannerHeight else 0.dp) + (if (showPickBanner) DraftBannerHeight else 0.dp) +
    (if (overdue) DraftBannerHeight else 0.dp)
  val day = selectedDay?.takeIf { it in 1..plan.dayCount }
  // 実際の経路・立ち寄りが計画の何日目か（日付の外・日付なしなら null）。日の色で計画の線と対応させる。
  val zone = remember { ZoneId.systemDefault() }
  val dayOfDate: (LocalDate?) -> Int? = { date ->
    val start = plan.startDate
    if (start == null || date == null) null else (date.toEpochDay() - start.toEpochDay() + 1).toInt().takeIf { it in 1..plan.dayCount }
  }
  val trackDayOf: (GpsTrack) -> Int? = { track -> dayOfDate(track.startTime.toInstant().atZone(zone).toLocalDate()) }
  // 実際の経路・立ち寄りの色は、その日の色そのもの（計画の線とは線の形で分ける）。日付の外・日付なしは灰青。
  val actualColor: (Int?) -> Color = { d -> d?.let { planDayColor(it) } ?: PathlyMapColors.PlanActualTrack }
  // 地図に出す実際の経路と立ち寄り（「実際も見る」の間だけ。日を選んでいればその日の分だけ）。
  val dayDate = day?.let { plan.dateOf(it) }
  val shownLines = if (showActualTracks) {
    actuals.linked.filter { day == null || trackDayOf(it.track) == day }.mapNotNull { linked ->
      actualLines[linked.track.id]?.let { linked.track.id to (actualColor(trackDayOf(linked.track)) to it) }
    }
  } else {
    emptyList()
  }
  val shownLive = liveTrack?.takeIf { showActualTracks && (day == null || trackDayOf(it) == day) }
  val shownStops = if (showActualTracks) actualStops.filter { dayDate == null || it.date == dayDate } else emptyList()
  // 押した経路・立ち寄りへ地図を寄せる（線を読み終えてから寄せるので、寄せる先の経路の id を持っておく）。
  // 押すたびに寄せ直すよう、押した回数も持つ（同じ経路を続けて押しても寄せる）。
  var focusRequest by remember { mutableStateOf<Pair<Long, Int>?>(null) }

  // 地図に出す場所の行（選んだ日だけ、または全部）。
  val shownItems = detail.items.filter { it.isPlace && (day == null || it.dayIndex == day) }
  val numbers = detail.placeNumbers

  // 出ているマーカーがすべて入るように寄せる（開いたとき・日を選び直したとき・行が増減したとき）。
  val fitKey = "$day:$showActualTracks:" + shownItems.joinToString(",") { "${it.place!!.placeId}" }
  var fittedFor by rememberSaveable { mutableStateOf<String?>(null) }
  // 右下の［全体］は、寄せる先（下の LaunchedEffect の points と同じもの）が 1 つでもあれば出す。
  // 場所の行が無い計画でも、結び付けた経路・立ち寄りがあればそこへ寄せられるようにする。
  val hasFitTarget = shownItems.isNotEmpty() ||
    shownLines.any { (_, line) -> line.second.any { it.isNotEmpty() } } ||
    !shownLive?.smoothedPoints.isNullOrEmpty() ||
    shownStops.isNotEmpty()
  // 右下の［全体］を押した回数。押すたびに寄せ直す（寄せる先が変わっていなくても）。
  var fitRequest by remember { mutableIntStateOf(0) }
  LaunchedEffect(mapLoaded, fitKey, fitRequest) {
    if (!mapLoaded || fittedFor == fitKey) return@LaunchedEffect
    fittedFor = fitKey
    // 計画の場所と、出している実際の経路・立ち寄り（「実際も見る」の間）が全部入るように寄せる。
    val points = shownItems.map { LatLng(it.place!!.latitude, it.place.longitude) } +
      shownLines.flatMap { (_, line) -> line.second.flatten().map { LatLng(it.latitude, it.longitude) } } +
      shownLive?.smoothedPoints.orEmpty().map { LatLng(it.latitude, it.longitude) } +
      shownStops.map { LatLng(it.stop.place.latitude, it.stop.place.longitude) }
    when {
      points.isEmpty() -> Unit

      points.distinct().size == 1 -> cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(points.first(), PLACE_ZOOM))

      else -> {
        val bounds = points.fold(LatLngBounds.builder()) { b, p -> b.include(p) }.build()
        cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, with(density) { FitPadding.roundToPx() }))
      }
    }
  }
  // 「実際のお出掛け」の行を押したら、その経路へ寄せる（線を読み終えるのを待つ。待ちきれなければ寄せない）。
  // 寄せる途中で鍵が変わると寄せるのが止まるので、鍵は押したことだけにし、線は中で待つ。
  LaunchedEffect(focusRequest) {
    val id = focusRequest?.first ?: return@LaunchedEffect
    val points = withTimeoutOrNull(FOCUS_WAIT_MILLIS) {
      snapshotFlow {
        (if (liveTrack?.id == id) liveTrack?.smoothedPoints.orEmpty() else actualLines[id]?.flatten().orEmpty())
          .map { LatLng(it.latitude, it.longitude) }
      }.first { it.isNotEmpty() }
    } ?: return@LaunchedEffect
    if (points.distinct().size == 1) {
      cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(points.first(), PLACE_ZOOM))
    } else {
      val bounds = points.fold(LatLngBounds.builder()) { b, p -> b.include(p) }.build()
      cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, with(density) { FitPadding.roundToPx() }))
    }
  }
  // 場所の行が無い計画で記録中の経路が結び付いていれば、記録中の経路へ寄せる（開いたとき 1 回。重ねた線が見えるように）。
  var fittedLive by rememberSaveable { mutableStateOf(false) }
  val livePoints = liveTrack?.smoothedPoints.orEmpty()
  LaunchedEffect(mapLoaded, livePoints.isNotEmpty(), shownItems.isEmpty()) {
    if (!mapLoaded || fittedLive || livePoints.isEmpty() || shownItems.isNotEmpty()) return@LaunchedEffect
    val bounds = livePoints.fold(LatLngBounds.builder()) { b, p -> b.include(LatLng(p.latitude, p.longitude)) }.build()
    cameraPositionState.move(CameraUpdateFactory.newLatLngBounds(bounds, with(density) { FitPadding.roundToPx() }))
    fittedLive = true
  }
  // 足した後は、足した日の見出しへ寄せる（足した行が見える所へ。日帰りは末尾へ）。行が増えてから動かす。
  // その日の「＋ 足す」が丸ごと見えていれば動かさない（足した行はそのすぐ上に出る）。
  var scrollToDay by remember { mutableStateOf<Int?>(null) }
  LaunchedEffect(detail.items.size) {
    val target = scrollToDay ?: return@LaunchedEffect
    scrollToDay = null
    val info = sheetListState.layoutInfo
    if (info.visibleItemsInfo.any { it.key == addEntryKey(target, plan.dayCount) && it.offset + it.size <= info.viewportEndOffset }) return@LaunchedEffect
    val index = if (plan.isDayTrip) sheetListState.layoutInfo.totalItemsCount - 1 else headerIndexOf(detail, target)
    index?.takeIf { it >= 0 }?.let { sheetListState.animateScrollToItem(it) }
  }
  // 日のチップ・日の見出しを押したら、シートもその日の見出しへ寄せる。
  LaunchedEffect(day) {
    if (day == null || plan.isDayTrip) return@LaunchedEffect
    headerIndexOf(detail, day)?.let { sheetListState.animateScrollToItem(it) }
  }
  // 地図から足す日: 選んでいる日（「すべて」なら最後の日）。日の終わりの「＋ 足す」からは、その日。
  val addDay = day ?: plan.dayCount
  val destinationOf: (Int) -> String = { d -> if (plan.isDayTrip) "この計画に足す" else "${dayLabel(plan, d)}に足す" }
  // 「＋ 足す」の「検索して足す」「地図で選ぶ」で選んだ日。登録のシートを開くときに足す日の初期にし、使ったら消す。
  var pendingAddDay by remember { mutableStateOf<Int?>(null) }

  // 新しく登録した場所を足したら、その日へシートを寄せる（足すのは登録が済んでから ViewModel が行う）。
  LaunchedEffect(viewModel) {
    viewModel.events.collect {
      if (it is PlanDetailEvent.PlaceAdded) {
        scrollToDay = it.day
        // 「地図で選ぶ」で畳んでいたら、足した行が見えるようにハーフへ戻す。
        if (sheetState.detent == SheetDetent.HIDDEN) sheetState.settleTo(SheetDetent.PEEK)
      }
    }
  }
  // 地図に見えている登録済みの場所（番号のマーカー・レイヤーで出した場所）は、近接確認で確かめない。
  val visibleRegistered = registeredPlaces.visible
  LaunchedEffect(inPlan, visibleRegistered) {
    viewModel.placeAdding.setPlacesShownOnMap(inPlan + visibleRegistered.map { it.placeId })
  }
  // 「地図で選ぶ」の帯は、シートが畳み切ってから戻されたら消す（押した直後はまだ畳み切っていない）。
  LaunchedEffect(pickOnMap) {
    if (!pickOnMap) return@LaunchedEffect
    snapshotFlow { sheetState.detent }.first { it == SheetDetent.HIDDEN }
    snapshotFlow { sheetState.detent }.first { it != SheetDetent.HIDDEN }
    pickOnMap = false
    pendingAddDay = null
  }
  // 「地図で選ぶ」の間に戻るを押したら、選ぶのをやめて計画のシートを戻す（計画の一覧へは戻らない）。
  // 保存していない変更のときの戻る（上の BackHandler）より後に置き、こちらを先に効かせる。
  BackHandler(enabled = pickOnMap && placeSheetTarget == null) {
    pickOnMap = false
    pendingAddDay = null
    sheetState.settleTo(SheetDetent.PEEK)
  }
  // 登録のシートを開いた場所へ地図を寄せる（シートの裏に隠れないように）。
  LaunchedEffect(placeSheetTarget) {
    placeSheetTarget?.registerLatLng()?.let { cameraPositionState.animate(CameraUpdateFactory.newLatLng(it)) }
  }
  // 地域の目印からその地域の範囲へ寄せ直す（選んだときと同じ合わせ方）。
  fun refitRegion(region: RegionMarker) {
    viewModel.placeAdding.regionMarkers.focus(region.placeId)
    scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(region.bounds.toLatLngBounds(), with(density) { FitPadding.roundToPx() })) }
  }
  // この地図で境界を描けるか。描ける間だけ、目印があるときに地図を明るくする（境界は明るい地図にしか描けない。記録画面と同じ）。
  var boundaryAvailable by remember { mutableStateOf(false) }
  val regionPlaceIds = remember(regionMarkers.markers) { regionMarkers.markers.map { it.placeId }.toSet() }
  // 地域の地名のチップ。地名でその地域へ寄せ直し、× でその目印を外す（記録画面と同じ）。
  val regionChips: @Composable () -> Unit = {
    RegionMarkerChips(
      markers = regionMarkers.markers,
      focusedPlaceId = regionMarkers.focusedPlaceId,
      onRefit = ::refitRegion,
      onClear = { viewModel.placeAdding.regionMarkers.remove(it.placeId) },
      onClearAll = viewModel.placeAdding.regionMarkers::clear,
      onMove = { region, to -> viewModel.placeAdding.regionMarkers.move(region.placeId, to) },
      onFold = { viewModel.placeAdding.regionMarkers.fold(it.placeId) },
      onBringUp = { viewModel.placeAdding.regionMarkers.bringUp(it.placeId, VISIBLE_REGION_CHIPS - 1) },
    )
  }
  // 登録のシートで足す日（初期は「＋ 足す」で選んだ日、無ければ今見ている日。「すべて」なら最後の日）。
  var registerDay by remember { mutableIntStateOf(addDay) }
  fun openRegister(target: PlaceSheetTarget) {
    registerDay = pendingAddDay ?: addDay
    pendingAddDay = null
    pickOnMap = false
    // 出ているスナックバー（取り消しは押すまで残る）が登録のボタンに重ならないように閉じる。
    onDismissSnackbar()
    infoWindow.close()
    placeSheetTarget = target
  }
  val registerOptions = PlaceRegisterOptions(
    initialWishlist = true,
    registerLabel = if (plan.isDayTrip) "登録して足す" else "登録して ${registerDay}日目に足す",
    // 登録済みの施設は登録し直さないので「登録して」を付けない（その場所を足す）。
    addExistingLabel = if (plan.isDayTrip) "足す" else "${registerDay}日目に足す",
    belowHeading = if (plan.isDayTrip) {
      null
    } else {
      { RegisterDayChips(dayCount = plan.dayCount, selected = registerDay, onSelect = { registerDay = it }) }
    },
    belowHeadingHeight = if (plan.isDayTrip) 0.dp else RegisterDayRowHeight,
    onRegister = { viewModel.placeAdding.prepareRegister(if (plan.isDayTrip) 1 else registerDay) },
  )
  // 検索で選んだ施設（地図の印を、未登録なら青いピン・登録済みならその場所の丸い印にする）。
  val searchResult = (placeSheetTarget as? PlaceSheetTarget.NewSearchResult)?.result
  // 計画に入っている場所も引けるよう、全部の場所から探す（入っていれば番号の印があるので、下で重ねて出さない）。
  val allPlaces = remember(placesState.items) { placesState.items.map { it.toRegisteredPlace() } }
  val searchPick = rememberSearchPick(searchResult, allPlaces, viewModel.placeAdding.placeEdit::registeredPlaceFor)

  Box(modifier = Modifier.fillMaxSize()) {
    GoogleMap(
      modifier = Modifier.fillMaxSize(),
      cameraPositionState = cameraPositionState,
      contentPadding = PaddingValues(top = topInset, bottom = mapBottomPadding),
      // 地域の境界を描くので、マップ ID を付ける（→ ADR 0046）。境界を出している間はダークモードでも明るくする。
      googleMapOptionsFactory = ::boundaryMapOptions,
      mapColorScheme = boundaryMapColorScheme(boundaryAvailable && regionPlaceIds.isNotEmpty()),
      properties = MapProperties(isMyLocationEnabled = hasLocationPermission),
      uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false, myLocationButtonEnabled = false),
      onMapLoaded = { mapLoaded = true },
      // 地図・施設のタップは、いつでも登録のシートを出す（記録画面・経路詳細と同じ）。
      onMapClick = { openRegister(PlaceSheetTarget.NewPoint(it)) },
      onPOIClick = { openRegister(PlaceSheetTarget.NewPoi(it)) },
    ) {
      // 登録済みの場所（レイヤーで出したとき）。押すと、この計画に足すかを聞く。
      // 「＋ 足す」の「地図で選ぶ」の途中なら、その日に足す。
      // 検索で選んだ登録済みの施設は下で 1 件だけ出すので、ここでは除く（二重に出さない）。
      RegisteredPlaceMarkers(registeredPlaces.visible.filter { it.placeId != searchPick.place?.placeId }, infoWindow) {
        dialog = PlanDialog.AddFromMap(it.placeId, it.name ?: "この場所", pendingAddDay ?: addDay)
        pendingAddDay = null
        pickOnMap = false
      }
      // 実際の経路（「実際も見る」の間）。その日の色の実線で、道に沿って描く。計画の線（点線の直線）・マーカーより奥。
      PlanActualTracks(
        lines = shownLines.map { it.second },
        liveTrack = shownLive?.let { actualColor(trackDayOf(it)) to it },
      )
      // 実際の立ち寄り（番号は日ごとに行った順）。
      PlanActualStops(shownStops, infoWindow, colorOf = { stop -> actualColor(dayOfDate(stop.date)) })
      // 計画の場所（日の色の番号）と、同じ日の中を順に結ぶ点線の直線（「すべて」のときは日ごとに色を変える）。
      PlanMapItems(
        items = shownItems,
        numbers = numbers,
        infoWindow = infoWindow,
        snippetOf = { item -> listOfNotNull(dayLabel(plan, item.dayIndex).takeIf { !plan.isDayTrip }, itemTimeLine(item)).joinToString(LIST_SEPARATOR).ifEmpty { null } },
        markerZIndex = PLAN_MARKER_Z_INDEX,
      )
      // 検索で選んだ施設の印（地図に施設のアイコンが無いこともあるので示す。記録画面と同じ）。
      searchResult?.takeIf { searchPick.place?.placeId !in inPlan }?.let { SearchPickMarker(it, searchPick, infoWindow) }
      // 検索の「地域」で出した地域の境界（目印と一緒に消える）。
      RegionBoundaries(regionPlaceIds, onAvailableChange = { boundaryAvailable = it })
      // 検索の「地域」で出した目印。押すとその地域の範囲へ寄せ直す（保存しない）。
      val regionIcons = rememberMarkerIconCache()
      regionMarkers.markers.forEach { region ->
        key(region.placeId) {
          val icon = remember(regionIcons, region.name) { regionIcons.createLabeled(null) { RegionMarkerBadge(region.name) } }
          val state = remember(region) { MarkerState(position = LatLng(region.latitude, region.longitude)) }
          MapMarker(
            icon = icon.icon,
            infoWindow = infoWindow,
            state = state,
            anchor = icon.anchor,
            onClick = { refitRegion(region) },
          )
        }
      }
    }

    // 検索窓を開いている間は、上のバー（日のチップ・帯）を出さない（検索窓の「場所｜地域」と重なるため）。
    if (!mapSearchOpen) {
      MapTopBar(
        modifier = Modifier.align(Alignment.TopCenter),
        leading = {
          MapBackTitle(
            title = plan.title,
            onBack = requestBack,
            onTitleClick = { dialog = PlanDialog.Title },
            titleClickLabel = "名前とメモを編集",
            modifier = Modifier.weight(1f),
          )
        },
        actions = {
          PlanLayersButton(
            registeredPlaces = registeredPlaces,
            linkedTrackCount = actuals.linked.size,
            showTracks = showActualTracks,
            onToggleTracks = viewModel.actuals::toggleShowTracks,
          )
          MapOverflowMenuButton { close ->
            DropdownMenuItem(text = { Text("名前とメモ") }, onClick = {
              close()
              dialog = PlanDialog.Title
            })
            DropdownMenuItem(text = { Text("日付と日数") }, onClick = {
              close()
              dialog = PlanDialog.Dates
            }, modifier = Modifier.testTag("planMenuDates"))
            // 結び付けも「保存」で入るので、一度も保存していない計画でも選べる（保存で計画と一緒に入る）。
            DropdownMenuItem(text = { Text("経路を結び付ける") }, onClick = {
              close()
              dialog = PlanDialog.Tracks
            }, modifier = Modifier.testTag("planMenuLinkTracks"))
            // 完了・中止は保存を待たずにすぐ入る（確認もスナックバーも出さない）。完了・中止は取り消せる。
            savedPlan?.let { saved ->
              PlanStatusMenuItems(
                plan = saved,
                cancelUndoOverlap = viewModel.status.cancelUndoOverlap(),
                onSetStatus = viewModel.status::setStatus,
                onUndo = viewModel.status::undoStatus,
                close = close,
              )
            }
            // 一度も保存していない計画には版が無いので出さない。
            if (!edit.isNew) {
              DropdownMenuItem(text = { Text("変更の履歴") }, onClick = {
                close()
                onOpenHistory()
              }, modifier = Modifier.testTag("planMenuHistory"))
            }
            if (edit.draftId != null) {
              DropdownMenuItem(text = { Text("下書きを捨てる") }, onClick = {
                close()
                dialog = PlanDialog.DiscardDraft
              })
            }
            if (!edit.isNew) {
              HorizontalDivider()
              DropdownMenuItem(
                text = { Text("この計画を削除", color = MaterialTheme.colorScheme.error) },
                onClick = {
                  close()
                  viewModel.deletePlan()
                },
                modifier = Modifier.testTag("planMenuDelete"),
              )
            }
          }
        },
        status = {
          if (draftUpdatedAt != null) {
            MapNoticeBanner(
              text = "下書きを編集中（${draftStamp(draftUpdatedAt)} に残した）",
              icon = R.drawable.ic_edit,
              onClick = { dialog = PlanDialog.DiscardDraft },
            )
          }
          if (showPickBanner) {
            MapNoticeBanner(text = "地図をタップして足す場所を選ぶ", icon = R.drawable.ic_add, onClick = null)
          }
          if (overdue) {
            MapNoticeBanner(
              text = "日付が過ぎました",
              icon = R.drawable.ic_event_note,
              onClick = null,
              modifier = Modifier.testTag("planOverdueBanner"),
              actions = {
                TextButton(onClick = { viewModel.status.setStatus(PlanStatus.DONE) }, modifier = Modifier.testTag("planOverdueDone")) { Text("完了にする") }
                TextButton(onClick = { viewModel.status.setStatus(PlanStatus.CANCELLED) }, modifier = Modifier.testTag("planOverdueCancel")) { Text("中止にする") }
              },
            )
          }
          completionBanner?.let { reason ->
            MapNoticeBanner(
              text = "$reason。\n完了にしますか？",
              icon = R.drawable.ic_check_circle,
              onClick = null,
              modifier = Modifier.testTag("planCompletionBanner"),
              maxLines = 2,
              actions = {
                TextButton(onClick = { viewModel.status.setStatus(PlanStatus.DONE) }, modifier = Modifier.testTag("planCompletionBannerDone")) { Text("完了にする") }
              },
            )
          }
          if (!plan.isDayTrip) DayChips(plan = detail, selectedDay = day, onSelect = onSelectDay)
          regionChips()
        },
      )
    }

    if (activeSheet.detent != SheetDetent.FULL) {
      MapControls(
        bottomInset = if (activeSheet.detent == SheetDetent.HIDDEN) SheetRestoreButtonInset else mapBottomPadding,
        modifier = Modifier.align(Alignment.BottomEnd),
      ) {
        if (hasFitTarget) {
          MapRoundButton(
            icon = R.drawable.ic_fit,
            contentDescription = "全体を見る",
            onClick = {
              fittedFor = null
              fitRequest++
            },
          )
        }
        if (hasLocationPermission) {
          MapRoundButton(
            icon = R.drawable.ic_my_location,
            contentDescription = "現在地へ移動",
            onClick = {
              requestCurrentLatLng(context) { latLng ->
                scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(latLng, PLACE_ZOOM)) }
              }
            },
          )
        }
      }
    }

    // 登録のシートを出している間は、計画のシートを下げる（閉じれば戻る）。
    if (placeSheetTarget == null) {
      FloatingSheet(
        state = sheetState,
        modifier = Modifier.align(Alignment.BottomCenter),
        restoreLabel = "▲ 計画に戻る",
      ) {
        PlanSheetContent(
          detail = detail,
          listState = sheetListState,
          selectedDay = day,
          status = savedPlan?.status,
          actions = PlanSheetActions(
            onPickPlaces = { dialog = PlanDialog.Places(it) },
            onSearchPlace = {
              pendingAddDay = it
              mapSearchBias = cameraPositionState.projection?.visibleRegion?.latLngBounds?.toGeoBounds()
              viewModel.placeAdding.startPlaceSearch()
              mapSearchOpen = true
            },
            onPickOnMap = {
              pendingAddDay = it
              pickOnMap = true
              sheetState.settleTo(SheetDetent.HIDDEN)
            },
            onAddMemo = { dialog = PlanDialog.NewMemo(it) },
            onSummaryClick = { dialog = PlanDialog.Dates },
            onDayClick = { onSelectDay(if (day == it) null else it) },
            onRemoveDay = viewModel::removeDay,
            onItemClick = { item ->
              val place = item.place
              if (place == null) {
                dialog = PlanDialog.EditItem(item.id)
              } else {
                scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(LatLng(place.latitude, place.longitude), PLACE_ZOOM)) }
              }
            },
            onEdit = { dialog = PlanDialog.EditItem(it.id) },
            onMoveToDay = { dialog = PlanDialog.MoveDay(it.id) },
            onOpenPlace = { item -> item.place?.let { onOpenPlace(it.placeId) } },
            onRemove = { viewModel.removeItem(it.id) },
            onReorder = viewModel::reorder,
            onOpenTrack = { onOpenTrack(it.id) },
            onFocusTrack = { track ->
              // 隠していれば出してから寄せる。別の日を選んでいれば、その経路の日（計画の日の外なら「すべて」）に切り替える
              // （選んだ日の経路しか出さないので、そのままだと線の無い所へ寄るだけになる）。
              if (!showActualTracks) viewModel.actuals.toggleShowTracks()
              if (day != null && trackDayOf(track) != day) onSelectDay(trackDayOf(track))
              focusRequest = track.id to ((focusRequest?.second ?: 0) + 1)
            },
            onStopClick = { stop ->
              scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(LatLng(stop.stop.place.latitude, stop.stop.place.longitude), PLACE_ZOOM)) }
            },
            onToggleActuals = viewModel.actuals::toggleShowTracks,
            onUnlinkTrack = { viewModel.setTrackLinked(it.id, linked = false) },
            onLinkTracks = { dialog = PlanDialog.Tracks },
          ),
          actuals = actuals,
          liveDistanceMeters = liveTrack?.totalDistanceMeters,
          trackColorOf = { track -> actualColor(trackDayOf(track)) },
          showActuals = showActualTracks,
          actualStops = actualStops,
          // 日付の無い日帰りは、立ち寄りをすべて 1 日目に出す。
          sheetDayOf = { date -> if (plan.startDate == null && plan.isDayTrip) 1 else dayOfDate(date) },
          stopColorOf = { stop -> if (stop.live) PathlyMapColors.CurrentStop else actualColor(dayOfDate(stop.date)) },
        )
        PlanEditActionsBar(
          edit = edit,
          onSaveDraft = { viewModel.saveDraft() },
          onSave = { viewModel.save() },
          onUndo = viewModel::undo,
          onRedo = viewModel::redo,
          modifier = Modifier.onSizeChanged { actionsBarHeight = with(density) { it.height.toDp() } },
        )
      }
    }

    // 新しく登録する場所のシート（場所タブ・記録画面と同じ登録のシートに、足す日と「登録して N日目に足す」を足す）。
    // 近くに登録済みの場所があれば、その場所を使うか新しく作るかを聞く（ADR-0009）。
    PlaceEditHost(
      placeEdit = viewModel.placeAdding.placeEdit,
      target = placeSheetTarget,
      onDismiss = { placeSheetTarget = null },
      modifier = Modifier.align(Alignment.BottomCenter),
      infoWindow = infoWindow,
      sheetState = placeSheetState,
      registerOptions = registerOptions,
      onRestoreTarget = { placeSheetTarget = it },
    )

    // シートの下端の操作の行（下書き・保存）が出ている間は、スナックバーをその上に出す
    // （取り消しは押すまで残るので、重なると保存が押せなくなる）。
    // 高さは伸び縮みの間ずっと変わるので、読むのは下の小さな関数の中だけにする（画面ごと組み直さないように）。
    LiftedSnackbarHost(
      liftBy = { if (placeSheetTarget == null && sheetState.detent != SheetDetent.HIDDEN) actionsBarHeight else 0.dp },
      snackbarHost = snackbarHost,
      modifier = Modifier.align(Alignment.BottomCenter),
    )

    // 地図はそのままに上端へ検索窓を重ねる（記録画面と同じ窓）。
    if (mapSearchOpen) {
      TrackingMapSearch(
        registerEnabled = true,
        selectedMode = mapSearchMode,
        onSelectMode = viewModel.placeAdding::setMapSearchMode,
        bias = mapSearchBias,
        onPredictPlaces = viewModel.placeAdding::predictPlacesNear,
        onFetchPlace = viewModel.placeAdding.placeEdit::fetchPlaceResult,
        onPredictRegions = viewModel.placeAdding::predictRegions,
        onFetchRegion = viewModel.placeAdding::fetchRegion,
        regionMarkers = regionMarkers,
        // 場所: 閉じて、その場所へ地図を寄せ、登録のシートを出す。
        onPlaceSelected = { result ->
          mapSearchOpen = false
          openRegister(PlaceSheetTarget.NewSearchResult(result))
        },
        // 地域: 閉じて、目印を出し、その地域の範囲へ地図を移す。
        // 「＋ 足す」から開いていれば、足す日（pendingAddDay）は残す（移った地域で地図をタップして足すことが多いため）。
        onRegionSelected = { region ->
          mapSearchOpen = false
          viewModel.placeAdding.regionMarkers.show(region)
          scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(region.bounds.toLatLngBounds(), with(density) { FitPadding.roundToPx() })) }
        },
        onClose = {
          mapSearchOpen = false
          pendingAddDay = null
        },
        modifier = Modifier.align(Alignment.TopCenter),
        belowModes = regionChips,
      )
    }

    // 場所を選ぶ（場所タブの一覧・地図を選ぶモードで、詳細の上に全画面で重ねる）。
    // 経路を結び付ける（全画面。押したら結び付ける・外す予定になり、「保存」で入る）。
    if (dialog == PlanDialog.Tracks) {
      PlanTrackPicker(
        tracks = viewModel.actuals.allTracks,
        linkedTrackIds = actuals.linkedTrackIds,
        trackPlans = viewModel.actuals.trackPlans,
        planId = edit.saved?.plan?.id ?: 0L,
        onToggle = { track, linked -> viewModel.setTrackLinked(track.id, linked) },
        onClose = { dialog = null },
      )
    }

    (dialog as? PlanDialog.Places)?.let { picking ->
      PlacePickerRoute(
        viewModel = placesViewModel,
        destination = destinationOf(picking.day),
        onAdd = {
          scrollToDay = picking.day
          viewModel.addPlaces(picking.day, it)
        },
        onClose = { dialog = null },
      )
    }
  }

  when (val d = dialog) {
    null, is PlanDialog.Places, PlanDialog.Tracks -> Unit

    PlanDialog.Title -> PlanTitleDialog(plan = plan, onSave = viewModel::updateTitleAndNote, onDismiss = { dialog = null })

    PlanDialog.Dates -> PlanDatesDialog(
      plan = plan,
      slots = detail.items.map { PlanSlot(it.id, it.dayIndex, it.position) },
      onSave = viewModel::setDates,
      onDismiss = { dialog = null },
      overlapOf = viewModel.status::overlappingPlan,
      outsideTracksOf = { start, days -> viewModel.tracksOutside(start, days).map { trackTitle(it, ZoneId.systemDefault(), LocalDate.now()) } },
    )

    is PlanDialog.NewMemo -> PlanItemDialog(
      item = null,
      onSave = { title, time, _, note ->
        scrollToDay = d.day
        viewModel.addMemo(d.day, title.orEmpty(), time, note)
      },
      onDismiss = { dialog = null },
    )

    PlanDialog.Leave -> LeaveDialog(
      isNew = edit.isNew,
      onSave = {
        dialog = null
        viewModel.save(leave = true)
      },
      onSaveDraft = {
        dialog = null
        viewModel.saveDraft(leave = true)
      },
      onDiscard = {
        dialog = null
        onBack()
      },
      onDismiss = { dialog = null },
    )

    PlanDialog.DiscardDraft -> ConfirmDialog(
      title = "下書きを捨てますか？",
      text = if (edit.isNew) "この計画はまだ保存していないので、計画ごと無くなります。" else "保存してある計画の中身に戻ります。",
      confirmLabel = "捨てる",
      onConfirm = {
        dialog = null
        viewModel.discardDraft()
      },
      onDismiss = { dialog = null },
      destructive = true,
    )

    is PlanDialog.AddFromMap -> ConfirmDialog(
      title = d.name,
      text = "この場所を${destinationOf(d.day)}。",
      confirmLabel = "足す",
      onConfirm = {
        dialog = null
        scrollToDay = d.day
        viewModel.addPlaces(d.day, listOf(d.placeId))
      },
      onDismiss = { dialog = null },
      confirmTestTag = "planAddFromMap",
    )

    is PlanDialog.EditItem -> ItemOrClose(detail, d.itemId, onMissing = { dialog = null }) { item ->
      PlanItemDialog(
        item = item,
        onSave = { title, time, stay, note -> viewModel.updateItem(item.id, title, time, stay, note) },
        onDismiss = { dialog = null },
      )
    }

    is PlanDialog.MoveDay -> ItemOrClose(detail, d.itemId, onMissing = { dialog = null }) { item ->
      PlanMoveDayDialog(
        plan = plan,
        current = item.dayIndex,
        onPick = { viewModel.moveItemToDay(item.id, it) },
        onDismiss = { dialog = null },
      )
    }
  }
}

/** スナックバーを [liftBy] の分（0 より大きければナビゲーションバーの分も）持ち上げて出す。 */
@Composable
private fun LiftedSnackbarHost(liftBy: () -> Dp, snackbarHost: @Composable (Modifier) -> Unit, modifier: Modifier = Modifier) {
  val lift = liftBy()
  snackbarHost(modifier.then(if (lift > 0.dp) Modifier.navigationBarsPadding().padding(bottom = lift) else Modifier))
}

/**
 * 計画のシートの下端に固定する操作の行（場所の詳細の「保存」の行と同じ形 → docs/specs/plans.md の「保存と下書き」）。
 * 押せるものがあるときだけ下から出し、無いうちはその分を一覧に回す。左に一つ戻す・進める、右に「下書き」「保存」。
 * 戻す・進めるは、押せないほうも薄く出す（押す所が動かないように）。
 */
@Composable
internal fun ColumnScope.PlanEditActionsBar(
  edit: PlanEditState,
  onSaveDraft: () -> Unit,
  onSave: () -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SheetActionsBar(
    visible = edit.showsEditActions,
    modifier = modifier,
    leading = {
      OutlinedIconButton(onClick = onUndo, enabled = edit.canUndo && !edit.isSaving, modifier = Modifier.testTag("planUndo")) {
        Icon(painterResource(R.drawable.ic_undo), contentDescription = "一つ戻す")
      }
      OutlinedIconButton(onClick = onRedo, enabled = edit.canRedo && !edit.isSaving, modifier = Modifier.testTag("planRedo")) {
        Icon(painterResource(R.drawable.ic_redo), contentDescription = "一つ進める")
      }
    },
  ) {
    // 保存はせずに下書きに残す（保存済みの計画でも）。
    OutlinedButton(
      onClick = onSaveDraft,
      enabled = edit.hasUnsavedChanges && !edit.isSaving,
      modifier = Modifier.testTag("planSaveDraft"),
    ) {
      Text("下書き", maxLines = 1)
    }
    // 書いている間は「保存中…」にして、どれも押せなくする（→ adr/0066）。
    Button(onClick = onSave, enabled = edit.canSave && !edit.isSaving, modifier = Modifier.testTag("planSave")) {
      Text(if (edit.isSaving) "保存中…" else "保存", maxLines = 1)
    }
  }
}

/** 保存していない変更があるときの戻る（保存・下書きに残す・捨てる。外を押せば編集を続ける）。 */
@Composable
private fun LeaveDialog(isNew: Boolean, onSave: () -> Unit, onSaveDraft: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("保存していない変更があります") },
    text = { Text(if (isNew) "保存しないと、この計画は作られません。" else "保存しないと、今の変更は計画に入りません。") },
    confirmButton = {
      Column(horizontalAlignment = Alignment.End) {
        TextButton(onClick = onSave, modifier = Modifier.testTag("planLeaveSave")) { Text("保存") }
        TextButton(onClick = onSaveDraft, modifier = Modifier.testTag("planLeaveDraft")) { Text("下書きに残す") }
        TextButton(onClick = onDiscard, modifier = Modifier.testTag("planLeaveDiscard")) {
          Text("捨てる", color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onDismiss) { Text("編集を続ける") }
      }
    },
  )
}

/** [itemId] の行があれば [content] を出し、無ければ（外した・消えた）ダイアログを閉じる。 */
@Composable
private fun ItemOrClose(detail: PlanDetail, itemId: Long, onMissing: () -> Unit, content: @Composable (PlanItem) -> Unit) {
  val item = detail.items.firstOrNull { it.id == itemId }
  if (item == null) LaunchedEffect(itemId) { onMissing() } else content(item)
}

/** シートの一覧の中の、[day] 日目の見出しの位置（先頭の要約の次から数える）。 */
private fun headerIndexOf(detail: PlanDetail, day: Int): Int? {
  if (day !in 1..detail.plan.dayCount) return null
  // 要約（1）＋ それより前の日ごとに、見出し（前の日の「＋ 足す」を添えて 1）＋ 行の数。予定外の立ち寄りは数えない。
  var index = 1
  for (d in 1 until day) index += 1 + detail.itemsOn(d).size
  return index
}

/** 日のチップ（すべて／N日目）。横にスクロールし、選んだチップが見える所まで寄せる。点はその日の色。 */
@Composable
internal fun DayChips(plan: PlanDetail, selectedDay: Int?, onSelect: (Int?) -> Unit) {
  val listState = rememberLazyListState()
  LaunchedEffect(selectedDay) {
    listState.animateScrollToItem(((selectedDay ?: 0) - 1).coerceAtLeast(0))
  }
  val chips = listOf<Int?>(null) + (1..plan.plan.dayCount).toList()
  LazyRow(
    state = listState,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("planDayChips"),
    horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
  ) {
    itemsIndexed(chips) { _, chipDay ->
      val selected = chipDay == selectedDay
      FilterChip(
        selected = selected,
        onClick = { onSelect(chipDay) },
        label = {
          Text(
            text = chipDay?.let { dayLabel(plan.plan, it) } ?: "すべて",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        leadingIcon = chipDay?.let { d -> { DayDot(planDayColor(d)) } },
        colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = FilterChipDefaults.filterChipElevation(elevation = PathlyElevation.floating),
        modifier = Modifier.testTag("planDayChip:${chipDay ?: 0}"),
      )
    }
  }
}

@Composable
private fun DayDot(color: Color) {
  Box(
    modifier = Modifier
      .size(10.dp)
      .clip(CircleShape)
      .background(color),
  )
}

/** 日のチップの行が上の区画で占める高さ（チップと間）。 */
internal val DayChipRowHeight = 40.dp
internal val FitPadding = 48.dp
internal const val PLACE_ZOOM = 16f

/**
 * ⋮ の「完了にする」「中止にする」（準備中・旅行中のとき）と「完了を取り消す」「中止を取り消す」（手で付けたときだけ）。
 * 中止を取り消すとほかの計画と日付が重なるときは、重なりを添えて押せなくする（日付を直してから取り消す）。
 */
@Composable
private fun PlanStatusMenuItems(plan: Plan, cancelUndoOverlap: Plan?, onSetStatus: (PlanStatus) -> Unit, onUndo: () -> Unit, close: () -> Unit) {
  if (PlanStatusRules.canFinishManually(plan)) {
    DropdownMenuItem(text = { Text("完了にする") }, onClick = {
      close()
      onSetStatus(PlanStatus.DONE)
    }, modifier = Modifier.testTag("planMenuDone"))
    DropdownMenuItem(text = { Text("中止にする") }, onClick = {
      close()
      onSetStatus(PlanStatus.CANCELLED)
    }, modifier = Modifier.testTag("planMenuCancel"))
  }
  if (PlanStatusRules.canUndoManually(plan)) {
    val label = if (plan.status == PlanStatus.CANCELLED) "中止を取り消す" else "完了を取り消す"
    val blockedBy = cancelUndoOverlap?.takeIf { plan.status == PlanStatus.CANCELLED }
    DropdownMenuItem(
      text = {
        Column {
          Text(label)
          if (blockedBy != null) {
            Text(
              text = "${overlapRange(plan)} は『${blockedBy.title}』と重なります",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      },
      onClick = {
        close()
        onUndo()
      },
      enabled = blockedBy == null,
      modifier = Modifier.testTag("planMenuUndoStatus"),
    )
  }
}

/** 重なりの文言の日付（「11/30〜12/1」）。 */
private fun overlapRange(plan: Plan): String {
  val format = java.time.format.DateTimeFormatter.ofPattern("M/d")
  val start = plan.startDate ?: return ""
  return "${format.format(start)}〜${format.format(plan.endDate!!)}"
}

/** 下書きの帯が上の区画で占める高さ。 */
internal val DraftBannerHeight = 48.dp

// 計画の番号のマーカーは、登録済みの場所のマーカーより上に描く。
internal const val PLAN_MARKER_Z_INDEX = 5f

/** 押した経路の線を読み終えるのを待つ長さ。 */
private const val FOCUS_WAIT_MILLIS = 5_000L

/** 下書きを残した日時（「11/27 0:23」）。 */
private fun draftStamp(date: java.util.Date): String = java.time.format.DateTimeFormatter.ofPattern("M/d H:mm")
  .format(date.toInstant().atZone(java.time.ZoneId.systemDefault()))

/** 登録のシートの対象の地点（地図をそこへ寄せる）。 */
private fun PlaceSheetTarget.registerLatLng(): LatLng? = when (this) {
  is PlaceSheetTarget.NewPoint -> latLng
  is PlaceSheetTarget.NewPoi -> poi.latLng
  is PlaceSheetTarget.NewSearchResult -> LatLng(result.latitude, result.longitude)
  is PlaceSheetTarget.Existing -> null
}

/** 登録のシートの「足す日」（1日目・2日目…）。横にスクロールする。点はその日の色。 */
@Composable
private fun RegisterDayChips(dayCount: Int, selected: Int, onSelect: (Int) -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(RegisterDayRowHeight)
      .testTag("planRegisterDays"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text("足す日", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.width(PathlySpacing.sm))
    Row(
      modifier = Modifier.horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
    ) {
      (1..dayCount).forEach { d ->
        FilterChip(
          selected = d == selected,
          onClick = { onSelect(d) },
          label = { Text("${d}日目", maxLines = 1) },
          leadingIcon = { DayDot(planDayColor(d)) },
          modifier = Modifier.testTag("planRegisterDay:$d"),
        )
      }
    }
  }
}

/** 登録のシートの「足す日」の行の高さ。 */
private val RegisterDayRowHeight = 48.dp
