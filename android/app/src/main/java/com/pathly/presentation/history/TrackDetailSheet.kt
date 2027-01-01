package com.pathly.presentation.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.track.PhotoArea
import com.pathly.domain.track.PhotoPlace
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.presentation.common.SheetTodoBanner
import com.pathly.presentation.common.WeatherCredit
import com.pathly.presentation.common.WishlistFlagButton
import com.pathly.presentation.common.formatDuration
import com.pathly.presentation.common.formatKm
import com.pathly.presentation.common.formatStay
import com.pathly.presentation.history.photos.PhotoArrangement
import com.pathly.presentation.history.photos.PhotoDragAutoScroll
import com.pathly.presentation.history.photos.PhotoDragGhost
import com.pathly.presentation.history.photos.PhotoDragState
import com.pathly.presentation.history.photos.PhotoDrop
import com.pathly.presentation.history.photos.PhotoDropArea
import com.pathly.presentation.history.photos.PhotoInsertion
import com.pathly.presentation.history.photos.PhotoItem
import com.pathly.presentation.history.photos.PhotoSelection
import com.pathly.presentation.history.photos.PhotoStrip
import com.pathly.presentation.history.photos.holdItemAt
import com.pathly.presentation.history.photos.photoDragSource
import com.pathly.presentation.history.photos.planInsertion
import com.pathly.presentation.stops.CurrentStopListBadge
import com.pathly.presentation.stops.LiveStopActions
import com.pathly.presentation.stops.StopNumberBadge
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.time.Instant
import java.util.Date
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

// 地図の上に重ねるシート（common の FloatingSheet）の中身（サマリ・立ち寄り一覧・選択バー）。

@Composable
internal fun TrackDetailSheet(
  track: TrackView,
  stops: List<StopView>,
  unresolvedCount: Int,
  selectionMode: Boolean,
  selectedStopIds: List<Uuid>,
  highlightedStopId: Uuid?,
  onFocusStop: (StopView) -> Unit,
  onEditStop: (StopView) -> Unit,
  onEditStopNote: (StopView) -> Unit,
  onEditStopDuration: (StopView) -> Unit,
  onReassignStop: (StopView) -> Unit,
  onDeleteStop: (StopView) -> Unit,
  onResolveNames: () -> Unit,
  // 同じ施設の確認待ち（→ adr/0037）の件数と、それを聞くダイアログを開く。
  sameFacilityPendingCount: Int,
  onOpenSameFacility: () -> Unit,
  onEnterSelection: (StopView) -> Unit,
  onToggleSelect: (StopView) -> Unit,
  onSelectAll: () -> Unit,
  onCancelSelection: () -> Unit,
  onDeleteSelected: () -> Unit,
  onMergeSelected: () -> Unit,
  modifier: Modifier = Modifier,
  // 地図のピンを押すたびに増える。同じ立ち寄りを押し直しても、その行まで送る。
  highlightNonce: Int = 0,
  // 期間の編集は軌跡点のインデックスで調整するので、点が2つ以上ある経路でだけ出す。
  canEditDuration: Boolean = true,
  // 場所 id ごとの行きたいの旗の見た目。立ち寄りの行の旗に使う（無ければ輪郭の旗）。
  wishlistFlags: Map<Uuid, WishlistFlag> = emptyMap(),
  // 保存済みの旗。立ち寄り中の行の旗は溜めずにすぐ入るので、こちらを見せる。
  savedWishlistFlags: Map<Uuid, WishlistFlag> = wishlistFlags,
  onToggleWishlist: (StopView) -> Unit = {},
  // 記録中の経路の立ち寄り中（まだ保存していない）。一覧は古い順なので最後に出す。⋮ は保存前でもできることだけ。
  liveStop: StopView? = null,
  liveActions: LiveStopActions = LiveStopActions(),
  // 立ち寄り id ごとの天気（添える行だけ）。
  stopWeather: Map<Uuid, StopWeatherState> = emptyMap(),
  // 立ち寄りの行の下と行の間に並べる写真。
  photoArrangement: PhotoArrangement = PhotoArrangement(),
  // 写真の帯の文言（出さないときは null）。
  photoBanner: String? = null,
  // 写真の追加の一覧を開く（立ち寄りの行からはその立ち寄り、帯からは null）。
  onOpenPhotoAdd: (StopView?) -> Unit = {},
  onOpenPhoto: (PhotoItem) -> Unit = {},
  // 「移動中」の区間を押したとき（その区間の時刻と、並んでいる写真）。
  onFocusInterval: (from: Date, to: Date, photoIds: List<Uuid>) -> Unit = { _, _, _ -> },
  // 撮影日時のない写真をまとめて選んでいる状態と、選んだ後の操作。
  photoSelection: PhotoSelection = PhotoSelection(),
  // 撮影日時のない写真をドラッグで置いたとき（null は「撮影日時なし」の欄）。
  onDropPhotos: (List<Uuid>, PhotoPlace?, PhotoInsertion) -> Unit = { _, _, _ -> },
  onSelectAllPhotos: () -> Unit = {},
  onCancelPhotoSelection: () -> Unit = {},
  onMovePhotos: () -> Unit = {},
  // 一覧をタップして置く写真（置き先を選んでいる間だけ）。置くと [onDropPhotos]。
  placingPhotoIds: List<Uuid> = emptyList(),
  onCancelPlacing: () -> Unit = {},
) {
  val listState = rememberLazyListState()
  // 記録の時間の外の写真の左端。立ち寄りの無い経路では、時間内の写真の並びに揃える。
  val outsideIndent = if (stops.isEmpty()) PathlySpacing.xs else STOP_PHOTO_INDENT
  // 立ち寄りを選んでいる間は、写真は選べない。
  val drag = remember { PhotoDragState() }
  val selection = photoSelection.copy(drag = drag).takeUnless { selectionMode }
  val dragging = drag.dragging
  val placing = placingPhotoIds.isNotEmpty()
  // 置き先の枠が出ている間。
  val open = dragging || placing
  // 置き先の枠が出ている間は、「移動中」を押しても地図は動かさない（押すのは置き先）。
  val focusInterval: (Date, Date, List<PhotoItem>) -> (() -> Unit)? = { from, to, photos ->
    if (open) null else ({ onFocusInterval(from, to, photos.map { it.id }) })
  }
  PhotoDragAutoScroll(drag, listState)
  // 選んだ写真は、画面に並んでいる順で差し込む。並びが変わらなければ何もしない。
  val insert: (List<Uuid>, PhotoDrop) -> Unit = { ids, drop ->
    val moving = photoArrangement.inDisplayOrder(stops).map { it.id }.filter { it in ids }
    planInsertion(photoArrangement.at(drop.place, stops), moving, drop.insertBefore)?.let { onDropPhotos(moving, drop.place, it) }
  }
  val place: (PhotoDrop) -> Unit = { drop ->
    insert(placingPhotoIds, drop)
    onCancelPlacing()
  }
  SideEffect {
    drag.onPlace = place
    drag.sectionOf = { photoArrangement.at(it, stops) }
    drag.placingIds = placingPhotoIds
  }
  // 先頭を見ているときに枠が出たら、先頭のままにする（上に増える「開始前」の枠が隠れないように）。
  val keepTop = { if (!listState.canScrollBackward) listState.requestScrollToItem(0) }
  // 地図のピン／行タップで選ばれた立ち寄りを、一覧の見える位置へ寄せる（地図↔一覧の連動）。
  LaunchedEffect(highlightedStopId, highlightNonce, stops) {
    val id = highlightedStopId ?: return@LaunchedEffect
    val index = stops.indexOfFirst { it.id == id }
    // 一覧は「開始前」の後、立ち寄りごとに「間の写真」と「行」の 2 項目。
    if (index >= 0) listState.animateScrollToItem(1 + index * 2)
  }

  // 写真の帯は、差し替える前の見出しと同じ高さにする（一覧が上下にずれないように）。
  var summaryHeight by remember { mutableIntStateOf(0) }
  val photoBarHeight = Modifier.heightIn(min = with(LocalDensity.current) { summaryHeight.toDp() })

  Column(modifier = modifier.fillMaxWidth()) {
    // 固定ヘッダー（スクロールしても消えない）。選択中は選択バーへ差し替える。
    if (selectionMode) {
      // まとめられるのは同じ場所への訪問が2件以上のときだけ（違う場所が混ざると、
      // どれが正か決められない → adr/0024）。
      val selected = stops.filter { it.id in selectedStopIds }
      SelectionBar(
        selectedCount = selectedStopIds.size,
        totalCount = stops.size,
        canMerge = selected.size >= 2 && selected.distinctBy { it.place.id }.size == 1,
        onSelectAll = onSelectAll,
        onDelete = onDeleteSelected,
        onMerge = onMergeSelected,
        onCancel = onCancelSelection,
      )
    } else if (placing) {
      PhotoPlacingBar(count = placingPhotoIds.size, onCancel = onCancelPlacing, modifier = photoBarHeight)
    } else if (photoSelection.selecting) {
      PhotoSelectionBar(
        selectedCount = photoSelection.selectedIds.size,
        onSelectAll = onSelectAllPhotos,
        onMove = {
          keepTop()
          onMovePhotos()
        },
        onCancel = onCancelPhotoSelection,
        modifier = photoBarHeight,
      )
    } else {
      TrackSummaryHeader(
        modifier = Modifier.onSizeChanged { summaryHeight = it.height }.heightIn(min = HEADER_MIN_HEIGHT),
        track = track,
        stops = stops,
        unresolvedCount = unresolvedCount,
        onResolveNames = onResolveNames,
        sameFacilityPendingCount = sameFacilityPendingCount,
        onOpenSameFacility = onOpenSameFacility,
        showWeatherCredit = stops.any { stopWeather[it.id] is StopWeatherState.Available },
        photoBanner = photoBanner,
        onOpenPhotoBanner = { onOpenPhotoAdd(null) },
      )
    }
    // 立ち寄り一覧（ここだけスクロール）。シートの残り領域を埋め、独立してスクロールする。
    // 撮影日時のない写真のドラッグは、一覧の外側のこの箱が受ける。
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .photoDragSource(
          drag = drag,
          idsFor = { id -> if (id in photoSelection.selectedIds) photoSelection.selectedIds.toList() else listOf(id) },
          onLongPress = { photoSelection.onToggle(it) },
          onDrop = insert,
          onPlace = place,
          isScrolling = { listState.isScrollInProgress },
          hold = listState::holdItemAt,
        ),
    ) {
      LazyColumn(
        state = listState,
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = SheetContentHorizontalPadding),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
        // ドラッグしている間は指で一覧を送らない（送るのは端での送りだけ → adr/0051 と同じ）。
        userScrollEnabled = !dragging,
      ) {
        item(key = "photosBeforeStart") {
          PhotoDropArea(drag, "beforeStart", PhotoPlace(PhotoArea.BEFORE_START), "開始前", photoArrangement.beforeStart.isEmpty()) {
            OutsideRecordPhotos("開始前", photoArrangement.beforeStart, recordedAt = track.startTime, indent = outsideIndent, onOpen = onOpenPhoto, selection = selection)
          }
        }
        stops.forEachIndexed { index, stop ->
          // 行と分けた項目にする（枠が出ても、行と写真の項目は中の位置が変わらない）。
          item(key = "between:${stop.id}") {
            val between = photoArrangement.between[index].orEmpty()
            val betweenPlace = if (index == 0) PhotoPlace(PhotoArea.BEFORE_STOPS) else PhotoPlace(PhotoArea.AFTER_STOP, stops[index - 1].id)
            PhotoDropArea(drag, "between:$index", betweenPlace, "移動中", between.isEmpty()) {
              val from = stops.getOrNull(index - 1)?.departureTime ?: track.startTime
              BetweenStopsPhotos(
                photos = between,
                from = from,
                to = stop.arrivalTime,
                onOpen = onOpenPhoto,
                selection = selection,
                onClick = focusInterval(from, stop.arrivalTime, between),
              )
            }
          }
          item(key = stop.id) {
            PhotoDropArea(drag, "stop:${stop.id}", PhotoPlace(PhotoArea.AT_STOP, stop.id), label = "", empty = false) {
              StopRow(
                stop = stop,
                number = index + 1,
                highlighted = stop.id == highlightedStopId,
                selectionMode = selectionMode,
                selected = stop.id in selectedStopIds,
                // 置き先を選んでいる間に行へ届くのは、読み上げからの操作だけ（指のタップは一覧の外側で受ける）。
                onFocus = { if (placing) place(PhotoDrop(PhotoPlace(PhotoArea.AT_STOP, stop.id), null)) else onFocusStop(stop) },
                onEdit = { onEditStop(stop) },
                onEditNote = { onEditStopNote(stop) },
                onEditDuration = { onEditStopDuration(stop) },
                canEditDuration = canEditDuration,
                onReassign = { onReassignStop(stop) },
                onDelete = { onDeleteStop(stop) },
                onToggleSelect = { onToggleSelect(stop) },
                // 置き先を選んでいる間は、長押ししても立ち寄りの選択に入らない。
                onEnterSelection = { if (!placing) onEnterSelection(stop) },
                wishlistFlag = wishlistFlags[stop.place.id] ?: WishlistFlag.NONE,
                onToggleWishlist = { onToggleWishlist(stop) },
                weather = stopWeather[stop.id],
                onAddPhoto = if (track.isActive) null else ({ onOpenPhotoAdd(stop) }),
              )
              photoArrangement.atStop[stop.id]?.let {
                PhotoStrip(it, onOpen = onOpenPhoto, selection = selection, modifier = Modifier.padding(start = STOP_PHOTO_INDENT, bottom = PathlySpacing.xs))
              }
            }
          }
        }
        // 最後の立ち寄りの後の写真（立ち寄りが無い経路では、写真はすべてここ）。
        val last = photoArrangement.between[stops.size]
        item(key = "photosAfterStops") {
          val lastPlace = if (stops.isEmpty()) PhotoPlace(PhotoArea.BEFORE_STOPS) else PhotoPlace(PhotoArea.AFTER_STOP, stops.last().id)
          PhotoDropArea(drag, "between:last", lastPlace, if (stops.isEmpty()) "記録の時間内" else "移動中", last == null) {
            last?.let {
              if (stops.isEmpty()) {
                PhotoStrip(it, onOpen = onOpenPhoto, selection = selection, modifier = Modifier.padding(horizontal = PathlySpacing.xs, vertical = PathlySpacing.xs))
              } else {
                val from = stops.last().departureTime
                val to = track.endTime ?: from
                BetweenStopsPhotos(it, from = from, to = to, onOpen = onOpenPhoto, selection = selection, onClick = focusInterval(from, to, it))
              }
            }
          }
        }
        item(key = "photosAfterEnd") {
          PhotoDropArea(drag, "afterEnd", PhotoPlace(PhotoArea.AFTER_END), "終了後", photoArrangement.afterEnd.isEmpty()) {
            OutsideRecordPhotos("終了後", photoArrangement.afterEnd, recordedAt = track.endTime ?: track.startTime, indent = outsideIndent, onOpen = onOpenPhoto, selection = selection)
          }
        }
        item(key = "photosUndated") {
          PhotoDropArea(drag, "undated", null, "撮影日時なし", photoArrangement.undated.isEmpty()) {
            UndatedPhotos(photoArrangement.undated, indent = outsideIndent, onOpen = onOpenPhoto, selection = selection)
          }
        }
        // 選んでまとめて消す間は、まだ保存していない立ち寄り中は出さない（選べないため）。
        if (liveStop != null && !selectionMode) {
          item(key = "live") {
            LiveStopRow(
              stop = liveStop,
              actions = liveActions,
              onFocus = { onFocusStop(liveStop) },
              canEditArrival = canEditDuration,
              wishlistFlag = savedWishlistFlags[liveStop.place.id] ?: WishlistFlag.NONE,
              onToggleWishlist = { onToggleWishlist(liveStop) },
            )
          }
        }
        // 短い一覧でも、枠が増えた分を送り戻して掴んだ写真を指の下に留められるように。
        if (dragging) item(key = "liftRoom") { Spacer(Modifier.fillParentMaxHeight(LIFT_ROOM)) }
      }
      PhotoDragGhost(drag, photoArrangement)
    }
  }
}

/** 行の下の写真の字下げ（番号の丸の分だけ下げて、場所名の下にそろえる）。 */
private val STOP_PHOTO_INDENT = 44.dp

/** 移動中の点線の位置（番号の丸の中心）。 */
private val MOVING_LINE_X = 18.dp

/**
 * 立ち寄りの行の間の写真。番号の丸の下を通る点線で「移動中」を示し、区間の時刻を添える。
 */
@Composable
private fun BetweenStopsPhotos(photos: List<PhotoItem>, from: Date, to: Date, onOpen: (PhotoItem) -> Unit, selection: PhotoSelection?, onClick: (() -> Unit)?) {
  if (photos.isEmpty()) return
  val lineColor = MaterialTheme.colorScheme.outline
  Column(
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
    modifier = Modifier
      .fillMaxWidth()
      .clickable(enabled = onClick != null, onClickLabel = "地図でこの区間を見る") { onClick?.invoke() }
      .drawBehind {
        val x = MOVING_LINE_X.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx(), pathEffect = dash)
      }
      .padding(start = STOP_PHOTO_INDENT, top = PathlySpacing.xs, bottom = PathlySpacing.xs)
      .testTag("movingPhotos"),
  ) {
    Text(
      text = "移動中 ${DateFormatters.shortTime(from)}–${DateFormatters.shortTime(to)}",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PhotoStrip(photos, onOpen = onOpen, selection = selection)
  }
}

/** 記録の時間の外の写真。撮った時刻を添え、[recordedAt]（記録の開始か終了）と別の日なら日付も出す。 */
@Composable
private fun OutsideRecordPhotos(label: String, photos: List<PhotoItem>, recordedAt: Date, indent: Dp, onOpen: (PhotoItem) -> Unit, selection: PhotoSelection?) {
  fun takenAt(instant: Instant): String {
    val date = Date.from(instant)
    val day = DateFormatters.shortDate(date)
    val time = DateFormatters.shortTime(date)
    return if (day == DateFormatters.shortDate(recordedAt)) time else "$day $time"
  }
  // 見出しの時刻は、撮影日時のある写真だけから出す。
  val times = photos.mapNotNull { it.takenAt }.map(::takenAt)
  Column(
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
    modifier = Modifier.fillMaxWidth().padding(start = indent, top = PathlySpacing.xs, bottom = PathlySpacing.xs),
  ) {
    Text(
      text = when {
        times.isEmpty() -> label
        times.first() == times.last() -> "$label ${times.first()}"
        else -> "$label ${times.first()}–${times.last()}"
      },
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PhotoStrip(photos, onOpen = onOpen, selection = selection)
  }
}

/** 「撮影日時なし」の欄。「+N」にまとめず、折り返して全部並べる。 */
@Composable
private fun UndatedPhotos(photos: List<PhotoItem>, indent: Dp, onOpen: (PhotoItem) -> Unit, selection: PhotoSelection?) {
  Column(
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
    modifier = Modifier.fillMaxWidth().padding(start = indent, top = PathlySpacing.xs, bottom = PathlySpacing.xs).testTag("undatedPhotos"),
  ) {
    Text(text = "撮影日時なし", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    PhotoStrip(photos, onOpen = onOpen, selection = selection, wrapAll = true)
  }
}

/** 写真を選んでいる間の固定ヘッダー（立ち寄りの [SelectionBar] と同じ形）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoSelectionBar(selectedCount: Int, onSelectAll: () -> Unit, onMove: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
  Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = modifier.fillMaxWidth()) {
    FlowRow(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = SheetContentHorizontalPadding, end = PathlySpacing.sm, top = PathlySpacing.xs, bottom = PathlySpacing.xs),
      horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
      verticalArrangement = Arrangement.Center,
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      Text(text = "${selectedCount}件選択中", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      TextButton(onClick = onSelectAll) { Text("すべて選ぶ") }
      TextButton(onClick = onCancel) { Text("やめる") }
      TextButton(onClick = onMove) { Text("場所を変える") }
    }
  }
}

// 見出しと写真の帯の最小の高さ（帯のボタン 1 段分）。
private val HEADER_MIN_HEIGHT = 56.dp

// 掴んでいる間、一覧の末尾に足す余白（一覧の高さに対する割合）。
private const val LIFT_ROOM = 0.5f

/** 写真の置き先を一覧から選んでいる間の固定ヘッダー。 */
@Composable
private fun PhotoPlacingBar(count: Int, onCancel: () -> Unit, modifier: Modifier = Modifier) {
  Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = SheetContentHorizontalPadding, end = PathlySpacing.sm, top = PathlySpacing.xs, bottom = PathlySpacing.xs),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(text = "写真 ${count}件の置き先をタップ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
      TextButton(onClick = onCancel) { Text("やめる") }
    }
  }
}

/** 立ち寄り中の行（[StopRow] の立ち寄り中の形。記録画面のシートと経路詳細で共通）。 */
@Composable
internal fun LiveStopRow(
  stop: StopView,
  actions: LiveStopActions,
  onFocus: () -> Unit,
  canEditArrival: Boolean,
  wishlistFlag: WishlistFlag,
  onToggleWishlist: () -> Unit,
) {
  StopRow(
    stop = stop,
    number = 0,
    highlighted = false,
    selectionMode = false,
    selected = false,
    onFocus = onFocus,
    onEdit = { actions.onEditName(stop) },
    onEditNote = { actions.onEditNote(stop) },
    onEditDuration = { actions.onEditArrival(stop) },
    canEditDuration = canEditArrival,
    onReassign = { actions.onReassign(stop) },
    onDelete = { actions.onDismiss(stop) },
    onToggleSelect = {},
    onEnterSelection = {},
    wishlistFlag = wishlistFlag,
    onToggleWishlist = onToggleWishlist,
    live = true,
  )
}

/**
 * 経路の固定ヘッダー（シートの先頭）。スクロールしても消えないよう一覧の外に置く。
 * 見出し（名前・日付）と記録中の印は上のバー、経路への操作は ⋮ に置くので、ここは
 * 時刻・1 行の数字・出ているときだけの「やること」の帯だけにする（立ち寄りを足す脇役の操作は地図に浮かべる → docs/designs/ui-direction.md）。
 */
@Composable
internal fun TrackSummaryHeader(
  track: TrackView,
  stops: List<StopView>,
  unresolvedCount: Int,
  onResolveNames: () -> Unit,
  sameFacilityPendingCount: Int = 0,
  onOpenSameFacility: () -> Unit = {},
  showWeatherCredit: Boolean = false,
  photoBanner: String? = null,
  onOpenPhotoBanner: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(bottom = PathlySpacing.sm),
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
  ) {
    Column(modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding)) {
      // 1 行目: 時刻の範囲と所要時間（記録中は「記録中」）。
      val endTime = track.endTime
      val timePart = if (endTime != null) {
        val duration = formatDuration((endTime.time - track.startTime.time) / 1000 / 60)
        "${DateFormatters.shortTime(track.startTime)}–${DateFormatters.shortTime(endTime)}$LIST_SEPARATOR$duration"
      } else {
        "${DateFormatters.shortTime(track.startTime)}–記録中"
      }
      Text(text = timePart, style = MaterialTheme.typography.titleMedium)

      // 2 行目: 距離 ・ 地点数 ・ 立ち寄り件数。
      val stats = buildList {
        add(formatKm(track.totalDistanceMeters))
        add("${track.points.size}点")
        if (stops.isNotEmpty()) add("立ち寄り${stops.size}件")
      }.joinToString(LIST_SEPARATOR)
      Text(
        text = stats,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      // 欠落を含む経路は、距離のうちどれだけが「取れなかった区間の直線」かを出す。
      // 総距離には含めるが（補完ぶんは過大にならないので足す方が実際に近い）、実測ではないことは見せる。
      // 同じ場所で再開したときは補完ぶんが 0.0km になるので、箇所数を主語にして「0.0km」を見せない。
      if (track.hasGap) {
        val bridgedKm = (track.bridgedDistanceMeters / 1000.0 * 100).roundToInt() / 100.0
        Text(
          text = if (bridgedKm > 0.0) {
            "記録が途切れた区間が${track.gapCount}箇所（距離のうち $bridgedKm km は直線で補完・地図では点線）"
          } else {
            "記録が途切れた区間が${track.gapCount}箇所（ほぼ同じ場所で再開・地図では点線）"
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      // 天気を 1 つでも出しているときだけ、出典を添える。
      if (showWeatherCredit) WeatherCredit(testTag = "stopWeatherCredit")
    }

    // 出ているときだけの「やること」。条件付きで出るものは目立たせる（→ docs/designs/ui-direction.md の段分け）。
    // 場所を取得: googlePlaceId が無い場所を Google で命名する（オフラインで解決できなかった分の手動再実行）。
    if (unresolvedCount > 0) {
      SheetTodoBanner(text = "場所を取得（未取得 ${unresolvedCount}件）", onClick = onResolveNames, modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding))
    }
    // 同じ施設の場所があって、まとめるか別のまま残すかを決めていない（→ adr/0037）。
    if (sameFacilityPendingCount > 0) {
      SheetTodoBanner(text = "同じ施設の確認待ち ${sameFacilityPendingCount}件", onClick = onOpenSameFacility, modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding))
    }
    if (photoBanner != null) {
      SheetTodoBanner(text = photoBanner, onClick = onOpenPhotoBanner, modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding))
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectionBar(
  selectedCount: Int,
  totalCount: Int,
  canMerge: Boolean,
  onSelectAll: () -> Unit,
  onDelete: () -> Unit,
  onMerge: () -> Unit,
  onCancel: () -> Unit,
) {
  // 固定ヘッダー。地図・一覧と区別できるよう淡い背景を敷く。
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = Modifier.fillMaxWidth(),
  ) {
    // 操作は4つあり、横に並べると幅の狭い端末で右端（キャンセル）が切れる。
    // 収まらなければ折り返す（高さは伸びるが、押せないボタンができるよりよい）。
    FlowRow(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = SheetContentHorizontalPadding, end = PathlySpacing.sm, top = PathlySpacing.xs, bottom = PathlySpacing.xs),
      horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
      verticalArrangement = Arrangement.Center,
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "${selectedCount}件選択中",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
      TextButton(onClick = onSelectAll) {
        Text(if (selectedCount == totalCount && totalCount > 0) "すべて外す" else "すべて選ぶ")
      }
      // やめるは確定（まとめる・削除）の左に置く（→ docs/designs/ui.md の「ボタンとダイアログ」の並び）。
      TextButton(onClick = onCancel) { Text("やめる") }
      // 同じ場所への複数の訪問を1件にまとめる（到着は最も早い・出発は最も遅い・メモは連結）。
      TextButton(onClick = onMerge, enabled = canMerge) { Text("まとめる") }
      TextButton(onClick = onDelete, enabled = selectedCount > 0) {
        Text("削除", color = MaterialTheme.colorScheme.error)
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StopRow(
  stop: StopView,
  number: Int,
  highlighted: Boolean,
  selectionMode: Boolean,
  selected: Boolean,
  onFocus: () -> Unit,
  onEdit: () -> Unit,
  onEditNote: () -> Unit,
  onEditDuration: () -> Unit,
  canEditDuration: Boolean,
  onReassign: () -> Unit,
  onDelete: () -> Unit,
  onToggleSelect: () -> Unit,
  onEnterSelection: () -> Unit,
  wishlistFlag: WishlistFlag = WishlistFlag.NONE,
  onToggleWishlist: () -> Unit = {},
  // 立ち寄り中（まだ保存していない）の行。頭はティールの丸、時刻は「滞在中」、長押しの選択は無し。⋮ は保存前でもできることだけ
  // （到着時刻を編集・立ち寄り中をやめる。[onEditDuration] が到着時刻の編集、[onDelete] がやめる）。
  live: Boolean = false,
  weather: StopWeatherState? = null,
  // ⋮ の「写真を追加」（出さないときは null）。
  onAddPhoto: (() -> Unit)? = null,
) {
  val title = stop.place.displayName
  val note = stop.note?.takeIf { it.isNotBlank() }
  Row(
    // 通常はタップでフォーカス、長押しで選択モード。選択モード中はタップで選択トグル。
    // 地図で選ばれている立ち寄りは薄く強調する（地図↔一覧の連動）。
    modifier = Modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.medium)
      .background(
        if (highlighted) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
      )
      // 強調は色だけなので、読み上げにも伝える（複数選択の間はチェックが伝える）。
      .semantics { if (highlighted && !selectionMode) this.selected = true }
      .combinedClickable(
        onClick = { if (selectionMode) onToggleSelect() else onFocus() },
        onLongClick = { if (!selectionMode && !live) onEnterSelection() },
      )
      .padding(horizontal = PathlySpacing.xs, vertical = PathlySpacing.xs),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (live) {
      CurrentStopListBadge(modifier = Modifier.padding(end = PathlySpacing.md))
    } else if (selectionMode) {
      Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
    } else {
      // 訪問順の番号バッジ（地図のピン番号と対応）。
      StopNumberBadge(number = number, modifier = Modifier.padding(end = PathlySpacing.md))
    }
    Column(
      modifier = Modifier
        .weight(1f)
        .padding(vertical = PathlySpacing.xs),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium,
      )
      Text(
        text = if (live) {
          "${DateFormatters.shortTime(stop.arrivalTime)}–滞在中$LIST_SEPARATOR${formatDuration(stop.durationMinutes)}"
        } else {
          "${DateFormatters.shortTime(stop.arrivalTime)}" +
            "–${DateFormatters.shortTime(stop.departureTime)}" +
            LIST_SEPARATOR + formatStay(stop.durationMinutes)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      // 着いた時刻の天気（添える立ち寄りだけ）。
      if (weather != null) {
        StopWeatherBadge(weather, modifier = Modifier.padding(top = PathlySpacing.xxs))
      }
      // 自動で名前を決められなかった場所は、行から選べるようにする。
      if (!selectionMode && stop.place.needsPlaceChoice) {
        AssistChip(onClick = onReassign, label = { Text("場所を選ぶ ›") })
      }
      // メモがあれば時刻の下にインライン表示（長文は省略）。
      if (note != null) {
        Text(
          text = note,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(top = PathlySpacing.xxs),
        )
      }
    }
    if (!selectionMode) {
      // 気に入った場所をその場で「行きたい」へ（ワンタップ・もう一度で外す）。場所タブの一覧の旗と同じ見た目。
      // 同じ場所への立ち寄りが何行あっても、旗は場所単位なので全部そろって変わる。
      WishlistFlagButton(flag = wishlistFlag, onClick = onToggleWishlist)
      // ほかの操作はまとめてオーバーフローメニューに（行の横幅を圧迫して場所名が潰れるのを防ぐ）。
      Box {
        var menuOpen by remember { mutableStateOf(false) }
        IconButton(onClick = { menuOpen = true }) {
          Icon(
            painter = painterResource(R.drawable.ic_more_vert),
            contentDescription = "操作",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
          DropdownMenuItem(
            text = { Text(if (note != null) "メモを編集" else "メモを書く") },
            onClick = {
              menuOpen = false
              onEditNote()
            },
          )
          DropdownMenuItem(
            text = { Text("名前を編集") },
            onClick = {
              menuOpen = false
              onEdit()
            },
          )
          // 区切り方が実態とずれたとき用（信号待ちで切れる・屋内で座標が固まる）。
          if (canEditDuration) {
            DropdownMenuItem(
              text = { Text(if (live) "到着時刻を編集" else "滞在時間を編集") },
              onClick = {
                menuOpen = false
                onEditDuration()
              },
            )
          }
          if (onAddPhoto != null) {
            DropdownMenuItem(
              text = { Text("写真を追加") },
              onClick = {
                menuOpen = false
                onAddPhoto()
              },
            )
          }
          // 誤検知の訂正: この訪問だけ正しい場所へ付け替える。
          DropdownMenuItem(
            text = { Text("場所を選び直す") },
            onClick = {
              menuOpen = false
              onReassign()
            },
          )
          DropdownMenuItem(
            text = { Text(if (live) "立ち寄り中をやめる" else "削除", color = MaterialTheme.colorScheme.error) },
            onClick = {
              menuOpen = false
              onDelete()
            },
          )
        }
      }
    }
  }
}
