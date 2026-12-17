package com.pathly.presentation.plans

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.R
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanRowChange
import com.pathly.domain.query.PlanRowDiff
import com.pathly.domain.query.PlanVersionDiff
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.ConfirmDialog
import com.pathly.presentation.common.DefaultMapLocation
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.MapBackTitle
import com.pathly.presentation.common.MapControls
import com.pathly.presentation.common.MapNoticeBanner
import com.pathly.presentation.common.MapOverflowMenuButton
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.MapTopBar
import com.pathly.presentation.common.MapTopBarInset
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetRestoreButtonInset
import com.pathly.presentation.common.heightOf
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.common.rememberLocationPermitted
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.requestCurrentLatLng
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

/**
 * 版を見る（履歴の一覧で版の行を押す → docs/specs/plans.md の「版を見る」）。詳細と同じ地図とシートで、その版を読むだけで開く。
 * ⋮ の「この版から編集する」で、その版の中身を保存していない変更として詳細に読み込む（[onEdited] で詳細へ戻る）。
 */
@Composable
fun PlanVersionRoute(
  viewModel: PlanDetailViewModel,
  versionId: Uuid,
  onBack: () -> Unit,
  onEdited: () -> Unit,
) {
  val history by viewModel.history.log.collectAsStateWithLifecycle()
  // アプリが裏で落とされて戻ったときは、履歴をまだ読んでいない。
  LaunchedEffect(viewModel) { if (viewModel.history.log.value == null) viewModel.history.load() }
  val log = history ?: return
  val version = log.versions.firstOrNull { it.id == versionId }
  val detail = version?.detail
  if (detail == null) {
    // 読めない版・消えた版（計画を消したなど）は開けない。
    LaunchedEffect(Unit) { onBack() }
    return
  }
  val previous = log.previousOf(versionId)
  val diff = remember(log, versionId) { diffOf(previous, version) }
  var confirmReplace by remember { mutableStateOf(false) }
  val edit = {
    if (viewModel.history.editFromVersion(versionId)) onEdited()
  }
  PlanVersionContent(
    title = "${historyTime(version.createdAt)} の版",
    detail = detail,
    previous = previous?.detail,
    diff = diff,
    viewModel = viewModel,
    onBack = onBack,
    onEditFromVersion = { if (viewModel.history.hasEditsToReplace) confirmReplace = true else edit() },
  )
  if (confirmReplace) {
    ConfirmDialog(
      title = "この版で置き換えますか？",
      text = "保存していない変更（下書き）を、この版の中身で置き換えます。置き換えた後も、↶ で戻せます。",
      confirmLabel = "置き換える",
      onConfirm = {
        confirmReplace = false
        edit()
      },
      onDismiss = { confirmReplace = false },
      confirmTestTag = "planVersionReplace",
    )
  }
}

@Composable
private fun PlanVersionContent(
  title: String,
  detail: PlanDetail,
  previous: PlanDetail?,
  diff: PlanVersionDiff?,
  viewModel: PlanDetailViewModel,
  onBack: () -> Unit,
  onEditFromVersion: () -> Unit,
) {
  val plan = detail.plan
  // 「実際も見る」（結び付いた経路は今のもの）。詳細と同じ切り替えを使う。
  val actuals by viewModel.actuals.state.collectAsStateWithLifecycle()
  val liveTrack by viewModel.actuals.liveTrack.collectAsStateWithLifecycle()
  val showActualTracks by viewModel.actuals.showTracks.collectAsStateWithLifecycle()
  val actualLines by viewModel.actuals.lines.collectAsStateWithLifecycle()
  val actualStops by viewModel.actuals.stops.collectAsStateWithLifecycle()

  var selectedDay by rememberSaveable { mutableStateOf<Int?>(null) }
  val day = selectedDay?.takeIf { it in 1..plan.dayCount }
  val sheetState = rememberFloatingSheetState()
  val sheetListState = rememberLazyListState()
  val cameraPositionState = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(DefaultMapLocation, 11f) }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val density = LocalDensity.current
  val hasLocationPermission = rememberLocationPermitted()
  val infoWindow = rememberMapInfoWindowState()
  var mapLoaded by remember { mutableStateOf(false) }
  val banner = diff?.let { "1 つ前との違い: ${diffSummary(it)}" }
  val topInset = MapTopBarInset + (if (plan.isDayTrip) 0.dp else DayChipRowHeight) + (if (banner != null) DraftBannerHeight else 0.dp)

  val zone = remember { ZoneId.systemDefault() }
  val dayOfDate: (LocalDate?) -> Int? = { date ->
    val start = plan.startDate
    if (start == null || date == null) null else (date.toEpochDay() - start.toEpochDay() + 1).toInt().takeIf { it in 1..plan.dayCount }
  }
  val trackDayOf: (TrackView) -> Int? = { track -> dayOfDate(track.startTime.toInstant().atZone(zone).toLocalDate()) }
  val actualColor: (Int?) -> Color = { d -> d?.let { planDayColor(it) } ?: PathlyMapColors.PlanActualTrack }
  val dayDate = day?.let { plan.dateOf(it) }
  val shownLines = if (showActualTracks) {
    actuals.linked.filter { day == null || trackDayOf(it.track) == day }.mapNotNull { linked -> actualLines[linked.track.id]?.let { actualColor(trackDayOf(linked.track)) to it } }
  } else {
    emptyList()
  }
  val shownLive = liveTrack?.takeIf { showActualTracks && (day == null || trackDayOf(it) == day) }
  val shownStops = if (showActualTracks) actualStops.filter { dayDate == null || it.date == dayDate } else emptyList()
  val shownItems = detail.items.filter { it.isPlace && (day == null || it.dayIndex == day) }

  // 出ている場所（「実際も見る」の間は経路・立ち寄りも）がすべて入るように寄せる（開いたとき・日を選び直したとき・［全体］）。
  var fitRequest by remember { mutableIntStateOf(0) }
  // 開いたときは動かさずに寄せる（画面の切り替えの途中に動かすと、途中で止まって寄らないことがある）。
  var fitted by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(mapLoaded, day, showActualTracks, fitRequest) {
    if (!mapLoaded) return@LaunchedEffect
    val animate = fitted
    fitted = true
    val points = shownItems.map { LatLng(it.place!!.latitude, it.place.longitude) } +
      shownLines.flatMap { (_, line) -> line.flatten().map { LatLng(it.latitude, it.longitude) } } +
      shownStops.map { LatLng(it.stop.place.latitude, it.stop.place.longitude) }
    when {
      points.isEmpty() -> Unit

      else -> {
        val update = if (points.distinct().size == 1) {
          CameraUpdateFactory.newLatLngZoom(points.first(), PLACE_ZOOM)
        } else {
          CameraUpdateFactory.newLatLngBounds(points.fold(LatLngBounds.builder()) { b, p -> b.include(p) }.build(), with(density) { FitPadding.roundToPx() })
        }
        if (animate) cameraPositionState.animate(update) else cameraPositionState.move(update)
      }
    }
  }

  Box(modifier = Modifier.fillMaxSize().testTag("planVersion")) {
    GoogleMap(
      modifier = Modifier.fillMaxSize(),
      cameraPositionState = cameraPositionState,
      contentPadding = PaddingValues(top = topInset, bottom = sheetState.heightOf(sheetState.detent)),
      properties = MapProperties(isMyLocationEnabled = hasLocationPermission),
      uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false, myLocationButtonEnabled = false),
      onMapLoaded = { mapLoaded = true },
    ) {
      PlanActualTracks(lines = shownLines, liveTrack = shownLive?.let { actualColor(trackDayOf(it)) to it })
      PlanActualStops(shownStops, infoWindow, colorOf = { stop -> actualColor(dayOfDate(stop.date)) })
      PlanMapItems(
        items = shownItems,
        numbers = detail.placeNumbers,
        infoWindow = infoWindow,
        snippetOf = { item -> listOfNotNull(dayLabel(plan, item.dayIndex).takeIf { !plan.isDayTrip }, itemTimeLine(item)).joinToString(LIST_SEPARATOR).ifEmpty { null } },
        markerZIndex = PLAN_MARKER_Z_INDEX,
      )
    }

    MapTopBar(
      modifier = Modifier.align(Alignment.TopCenter),
      leading = { MapBackTitle(title = title, subtitle = plan.title, onBack = onBack, modifier = Modifier.weight(1f)) },
      actions = {
        MapOverflowMenuButton { close ->
          DropdownMenuItem(text = { Text("この版から編集する") }, onClick = {
            close()
            onEditFromVersion()
          }, modifier = Modifier.testTag("planVersionEdit"))
        }
      },
      status = {
        banner?.let { MapNoticeBanner(text = it, icon = R.drawable.ic_edit, onClick = null, maxLines = 2, modifier = Modifier.testTag("planVersionDiff")) }
        if (!plan.isDayTrip) DayChips(plan = detail, selectedDay = day, onSelect = { selectedDay = it })
      },
    )

    if (sheetState.detent != SheetDetent.FULL) {
      MapControls(
        bottomInset = if (sheetState.detent == SheetDetent.HIDDEN) SheetRestoreButtonInset else sheetState.heightOf(sheetState.detent),
        modifier = Modifier.align(Alignment.BottomEnd),
      ) {
        if (shownItems.isNotEmpty() || shownLines.isNotEmpty() || shownStops.isNotEmpty()) {
          MapRoundButton(icon = R.drawable.ic_fit, contentDescription = "全体を見る", onClick = { fitRequest++ })
        }
        if (hasLocationPermission) {
          MapRoundButton(
            icon = R.drawable.ic_my_location,
            contentDescription = "現在地へ移動",
            onClick = { requestCurrentLatLng(context) { latLng -> scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(latLng, PLACE_ZOOM)) } } },
          )
        }
      }
    }

    FloatingSheet(state = sheetState, modifier = Modifier.align(Alignment.BottomCenter), restoreLabel = "▲ 版に戻る") {
      PlanVersionSheet(
        detail = detail,
        previous = previous,
        diff = diff,
        selectedDay = day,
        visitedPlaceIds = actuals.visitedPlaceIds,
        visitedSummary = visitedSummary(detail, actuals),
        showActuals = showActualTracks.takeIf { actuals.linked.isNotEmpty() },
        onToggleActuals = viewModel.actuals::toggleShowTracks,
        onDayClick = { selectedDay = if (day == it) null else it },
        onItemClick = { item ->
          item.place?.let { place -> scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(LatLng(place.latitude, place.longitude), PLACE_ZOOM)) } }
        },
        listState = sheetListState,
      )
    }
  }
}

/**
 * 版を見る画面のシート: 要約・日の見出し・その版の行（1 つ前の版との違いの印つき）・外した行。並べ替え・編集・足すはできない。
 */
@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.PlanVersionSheet(
  detail: PlanDetail,
  previous: PlanDetail?,
  diff: PlanVersionDiff?,
  selectedDay: Int?,
  visitedPlaceIds: Set<Uuid>,
  visitedSummary: String?,
  /** 「実際も見る」が今オンか（結び付いた経路が無ければ null で出さない）。 */
  showActuals: Boolean?,
  onToggleActuals: () -> Unit,
  onDayClick: (Int) -> Unit,
  onItemClick: (PlanItemView) -> Unit,
  listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
) {
  val plan = detail.plan
  val entries = remember(detail, previous, diff) { versionSheetEntries(detail, previous, diff) }
  val numbers = detail.placeNumbers
  LaunchedEffect(selectedDay) {
    val target = selectedDay ?: return@LaunchedEffect
    val index = entries.indexOfFirst { it is VersionSheetEntry.Header && it.day == target }
    // 要約の行の分 1 つずらす。
    if (index >= 0) listState.animateScrollToItem(index + 1)
  }
  LazyColumn(
    state = listState,
    modifier = Modifier.weight(1f).fillMaxWidth().testTag("planVersionList"),
    contentPadding = PaddingValues(bottom = PathlySpacing.xl),
  ) {
    item(key = "summary") {
      PlanSummaryHeader(summary = planDateSummary(plan), visited = visitedSummary, onSummaryClick = null, showActuals = showActuals, onToggleActuals = onToggleActuals)
    }
    if (detail.items.isEmpty() && diff?.removed.isNullOrEmpty() && plan.isDayTrip) {
      item(key = "empty") {
        Text(
          text = "この版には行がありません",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding, vertical = PathlySpacing.md),
        )
      }
    }
    items(entries, key = { it.key }) { entry ->
      when (entry) {
        is VersionSheetEntry.Header -> DayHeader(
          label = dayLabel(plan, entry.day),
          color = planDayColor(entry.day),
          selected = entry.day == selectedDay,
          onClick = { onDayClick(entry.day) },
          onRemove = null,
        )

        is VersionSheetEntry.Row -> VersionItemRow(
          item = entry.item,
          number = numbers[entry.item.id],
          diff = entry.diff,
          visited = entry.item.place?.placeId?.let { it in visitedPlaceIds } == true,
          onClick = { onItemClick(entry.item) },
        )

        is VersionSheetEntry.Removed -> RemovedItemRow(entry.item)
      }
    }
  }
}

/** 版の 1 行。左から番号の丸（予定の行は小さな点）・名前と時刻とメモ・右に違いの印。変えた欄には前の値を添える。 */
@Composable
private fun VersionItemRow(item: PlanItemView, number: Int?, diff: PlanRowDiff?, visited: Boolean, onClick: () -> Unit) {
  val color = planDayColor(item.dayIndex)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(start = SheetContentHorizontalPadding - PathlySpacing.sm + HandleWidth, end = SheetContentHorizontalPadding)
      .testTag("planVersionItem:${item.id}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (item.isPlace && number != null) PlanNumberBadge(number = number, color = color) else SmallDot(MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.width(PathlySpacing.md))
    Column(modifier = Modifier.weight(1f).padding(vertical = PathlySpacing.sm)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = item.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (visited) {
          Icon(
            painter = painterResource(R.drawable.ic_check_circle),
            contentDescription = "行った",
            tint = PathlyTheme.statusColors.visited,
            modifier = Modifier.padding(start = PathlySpacing.xs).size(18.dp),
          )
        }
      }
      val changedTime = diff?.timeChanged == true || diff?.stayChanged == true
      val timeLine = itemTimeLine(item)
      if (timeLine != null || changedTime) {
        Text(
          text = (timeLine ?: "時刻なし") + (diff?.let { previousTimeNote(item, it) }?.let { "（前は $it）" } ?: ""),
          style = MaterialTheme.typography.bodySmall,
          color = if (changedTime) PathlyTheme.diffColors.changed else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (item.note != null || diff?.noteChanged == true) {
        Text(
          text = (item.note?.lineSequence()?.first() ?: "メモなし") + if (diff?.noteChanged == true) "（メモを変えた）" else "",
          style = MaterialTheme.typography.bodySmall,
          color = if (diff?.noteChanged == true) PathlyTheme.diffColors.changed else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    when (diff?.change) {
      PlanRowChange.ADDED -> ChangeLabel("＋足した", PathlyTheme.diffColors.added, "planVersionAdded:${item.id}")
      PlanRowChange.MOVED -> ChangeLabel("${diff.fromDay}日目から移した", PathlyTheme.diffColors.changed, "planVersionMoved:${item.id}")
      PlanRowChange.KEPT, null -> Unit
    }
  }
}

/** 前の時刻・滞在の目安（変わったものだけ。「10:00 着・1時間」。前が無しなら「なし」）。変わっていなければ null。 */
internal fun previousTimeNote(item: PlanItemView, diff: PlanRowDiff): String? {
  if (!diff.timeChanged && !diff.stayChanged) return null
  val parts = listOfNotNull(
    (diff.previousTime?.let { "${formatClock(it)} 着" } ?: "着く時刻なし").takeIf { diff.timeChanged },
    (diff.previousStay?.let { stayLabel(it) } ?: "滞在なし").takeIf { diff.stayChanged && item.isPlace },
  )
  return parts.joinToString(LIST_SEPARATOR).ifEmpty { null }
}

/** 1 つ前の版にあって、この版で外した行（外したの赤・取り消し線・番号なし）。 */
@Composable
private fun RemovedItemRow(item: PlanItemView) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = SheetContentHorizontalPadding - PathlySpacing.sm + HandleWidth, end = SheetContentHorizontalPadding)
      .testTag("planVersionRemoved"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    SmallDot(PathlyTheme.diffColors.removed)
    Spacer(modifier = Modifier.width(PathlySpacing.md))
    Text(
      text = item.label,
      style = MaterialTheme.typography.bodyLarge,
      color = PathlyTheme.diffColors.removed,
      textDecoration = TextDecoration.LineThrough,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f).padding(vertical = PathlySpacing.md),
    )
    ChangeLabel("この版で外した", PathlyTheme.diffColors.removed, null)
  }
}

@Composable
private fun ChangeLabel(text: String, color: Color, tag: String?) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelMedium,
    fontWeight = FontWeight.Bold,
    color = color,
    maxLines = 1,
    modifier = Modifier.padding(start = PathlySpacing.sm).then(if (tag != null) Modifier.testTag(tag) else Modifier),
  )
}

@Composable
private fun SmallDot(color: Color) {
  Box(modifier = Modifier.size(BadgeSize), contentAlignment = Alignment.Center) {
    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(color))
  }
}
