package com.pathly.presentation.plans

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.EdgeScrollAcceleration
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.presentation.common.WeatherCredit
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import sh.calvin.reorderable.rememberScroller
import java.time.LocalDate
import kotlin.uuid.Uuid

/** シートの行から呼ぶ操作。 */
internal class PlanSheetActions(
  /** 日の終わりの「＋ 足す」のメニューの「登録済みの場所から選ぶ」（引数は足す日）。 */
  val onPickPlaces: (Int) -> Unit,
  /** 「＋ 足す」のメニューの「検索して足す」（記録画面と同じ検索窓を地図の上端に重ねる）。 */
  val onSearchPlace: (Int) -> Unit,
  /** 「＋ 足す」のメニューの「地図で選ぶ」（シートを畳んで、地図をタップする案内を出す）。 */
  val onPickOnMap: (Int) -> Unit,
  /** 「＋ 足す」のメニューの「予定を足す」。 */
  val onAddMemo: (Int) -> Unit,
  /** 日付・日数の要約を押した（「日付と日数」を開く）。 */
  val onSummaryClick: () -> Unit,
  /** 要約の下の計画のメモ（空なら「メモを書く」）を押した（メモのダイアログを開く）。 */
  val onNoteClick: () -> Unit = {},
  /** 日の見出しを押した（地図にその日だけ出して寄せる）。 */
  val onDayClick: (Int) -> Unit,
  /** 日の見出しの ×（その日を消し、行は前の日の末尾へ）。 */
  val onRemoveDay: (Int) -> Unit,
  /** 行のタップ（場所の行は地図をその場所へ寄せ、予定の行は編集を開く）。 */
  val onItemClick: (PlanItemView) -> Unit,
  val onEdit: (PlanItemView) -> Unit,
  val onMoveToDay: (PlanItemView) -> Unit,
  val onOpenPlace: (PlanItemView) -> Unit,
  val onRemove: (PlanItemView) -> Unit,
  /** 並べ替えた結果（上から順の行の id・入った日）。 */
  val onReorder: (List<Pair<Uuid, Int>>) -> Unit,
  /** 「実際のお出掛け」の行の ⋮「経路の詳細を開く」。 */
  val onOpenTrack: (TrackView) -> Unit = {},
  /** 「実際のお出掛け」の行を押した（地図でその経路に寄せる）。 */
  val onFocusTrack: (TrackView) -> Unit = {},
  /** 実際の立ち寄りの行を押した（地図でその立ち寄りに寄せる）。 */
  val onStopClick: (ActualStop) -> Unit = {},
  /** 「実際も見る」の切り替え（地図とシートの両方）。 */
  val onToggleActuals: () -> Unit = {},
  /** 手の結び付きを外す。 */
  val onUnlinkTrack: (TrackView) -> Unit = {},
  /** 「経路を結び付ける」（null なら見出しに「結び付ける」を出さない）。 */
  val onLinkTracks: (() -> Unit)? = null,
)

/**
 * 計画の詳細のシートの中身: 日付・日数の要約、日ごとの見出しの下に並ぶ行、日の終わりの「＋ 足す」。
 * 行は左端の取っ手（⋮⋮）に触れて縦に動かすと、長押しなしで掴める（→ adr/0051）。
 */
@Composable
internal fun ColumnScope.PlanSheetContent(
  detail: PlanDetail,
  listState: LazyListState,
  actions: PlanSheetActions,
  /** 選んでいる日（見出しを目立たせる）。 */
  selectedDay: Int? = null,
  /** 計画と実績（行った・結び付いた経路）。 */
  actuals: PlanActualsState = PlanActualsState(),
  /** 記録中の経路の今の距離（記録中の行に出す）。 */
  liveDistanceMeters: Double? = null,
  /** 経路の印の色（計画の日の色）。 */
  trackColorOf: (TrackView) -> Color = { PathlyMapColors.PlanActualTrack },
  /** 「実際も見る」（計画の行に実際の立ち寄りを添え、予定外の立ち寄りを挟む）。 */
  showActuals: Boolean = false,
  /** 地図に出している実際の立ち寄り（日ごとの番号つき）。 */
  actualStops: List<ActualStop> = emptyList(),
  /** 立ち寄りの日付が計画の何日目か（日付の無い日帰りは 1、計画の日に入らなければ null）。 */
  sheetDayOf: (LocalDate?) -> Int? = { null },
  /** 立ち寄りの印の色（地図と同じ）。 */
  stopColorOf: (ActualStop) -> Color = { PathlyMapColors.PlanActualTrack },
  /** 保存済みの計画の状態（要約に添える。一度も保存していなければ null）。 */
  status: PlanStatus? = null,
  /** 天気を添える場所の行の予報（行の id → 予報）。 */
  forecasts: Map<Uuid, PlanForecast> = emptyMap(),
) {
  val plan = detail.plan
  // 開始日を変えた直後は、前の日付の予報が残っていることがある。日付の合うものだけを出す。
  val shownForecasts = forecasts.filter { (id, forecast) -> detail.items.any { it.id == id && plan.dateOf(it.dayIndex) == forecast.date } }
  val original = remember(detail) { slotsOf(detail) }
  val reorder = remember { PlanReorderState() }
  LaunchedEffect(original) { reorder.sync(original) }
  val slots = reorder.slots.ifEmpty { original }
  val itemsById = remember(detail) { detail.items.associateBy { it.id } }
  // 並べ替えの途中は、番号も今の並びで振り直して見せる（離す前から地図と同じ番号になる）。
  val numbers = remember(slots, itemsById) { placeNumbersOf(slots, itemsById) }
  val currentActions by rememberUpdatedState(actions)
  val currentOriginal by rememberUpdatedState(original)
  val haptic = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  // 掴んだ行を指に付けて動かし、一覧の上端・下端へ寄せている間は一覧を送る（端に寄せるほど速い）。
  // 行や日の見出しと入れ替えるのはライブラリ（Reorderable）。見出しと入れ替われば、その日へ移る。
  val acceleration = remember { EdgeScrollAcceleration(clock = SystemClock::uptimeMillis) }
  val reorderable = rememberReorderableLazyListState(
    lazyListState = listState,
    scrollThreshold = AutoScrollEdge,
    scroller = rememberScroller(
      scrollableState = listState,
      // 100 ミリ秒ごとに送る量。端に寄せ続けるほど速める。
      pixelAmountProvider = { with(density) { AutoScrollSpeedPerSecond.toPx() } / 10f * acceleration.factor() },
    ),
  ) { from, to ->
    // 一覧は、一番上に見えている行の key で位置を保つ。間に予定外の立ち寄りの行が挟まった相手と入れ替えると、その行が一番上のとき
    // 掴んだ行がその上（画面の外）へ押し出されて指から外れる（ライブラリは隣り合う行どうしのときだけ手当てする）。位置は番号のまま留める。
    listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    reorder.move(from.key, to.key)
  }
  val firstDay = (slots.firstOrNull() as? PlanSlotKey.Day)?.day

  val merged = remember(slots, itemsById, actualStops, showActuals) {
    if (showActuals) mergeActuals(slots, itemsById, actualStops, sheetDayOf) else MergedActuals()
  }
  val rendered = remember(slots, merged) { renderedEntries(slots, merged) }

  LazyColumn(
    state = listState,
    modifier = Modifier
      .weight(1f)
      .fillMaxWidth()
      .testTag("planSheetList"),
    contentPadding = PaddingValues(bottom = PathlySpacing.xl),
    // 掴んでいる間は指で一覧を送らない（送るのは端での送りだけ）。指を止めると取っ手が動きを受け取らない間があり、一覧が
    // 掴んだ所からの指の移動をまとめて 1 回の送りにして、掴んだ行を画面の外へ飛ばしていた（#288）。
    userScrollEnabled = !reorderable.isAnyItemDragging,
  ) {
    item(key = "summary") {
      PlanSummaryHeader(
        summary = planSummaryText(plan, status),
        showForecastCredit = shownForecasts.values.any { it is PlanForecast.Available },
        visited = visitedSummary(detail, actuals),
        onSummaryClick = actions.onSummaryClick,
        note = plan.note,
        onNoteClick = actions.onNoteClick,
        // 結び付いた経路があるときだけ「実際も見る」を出す。
        showActuals = showActuals.takeIf { actuals.linked.isNotEmpty() },
        onToggleActuals = actions.onToggleActuals,
      )
    }
    items(rendered, key = { it.key }) { entry ->
      when (entry) {
        // 日の見出しも入れ替えの相手にする（越えれば別の日へ）。いちばん上の見出しより上へは出さない。
        // 前の日の「＋ 足す」は見出しと 1 つの行にする（行が見出しを越える＝隣どうしの入れ替え。間に挟まると、ライブラリの思う位置より
        // 1 つ先へ入り、一覧の上端では画面の外へ出て掴みが切れる。#288）。
        is SheetEntry.Header -> ReorderableItem(reorderable, key = entry.key, enabled = entry.day != firstDay) {
          Column {
            entry.addBefore?.let { previous ->
              AddToDayRow(
                day = previous,
                label = "${dayLabel(plan, previous)}に足す",
                color = planDayColor(previous),
                actions = actions,
              )
            }
            DayHeader(
              label = dayLabel(plan, entry.day),
              color = planDayColor(entry.day),
              selected = entry.day == selectedDay,
              onClick = { actions.onDayClick(entry.day) },
              onRemove = { actions.onRemoveDay(entry.day) },
            )
          }
        }

        is SheetEntry.Add -> Box(modifier = Modifier.animateItem()) {
          AddToDayRow(
            day = entry.day,
            label = if (plan.isDayTrip) "この計画に足す" else "${dayLabel(plan, entry.day)}に足す",
            color = planDayColor(entry.day),
            actions = actions,
          )
        }

        is SheetEntry.Actual -> ActualStopRow(
          actual = entry.stop,
          color = stopColorOf(entry.stop),
          onClick = { actions.onStopClick(entry.stop) },
        )

        SheetEntry.OutsideHeader -> Text(
          text = "計画の日の外の立ち寄り",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding, vertical = PathlySpacing.sm),
        )

        is SheetEntry.Item -> {
          val item = itemsById[entry.itemId] ?: return@items
          val index = slots.indexOfFirst { it.key == entry.key }
          val day = dayOfSlot(slots, index)
          // 掴んで元と違う日に入っている間は、移す先の日を行に出す。
          val originalDay = remember(original, entry.key) { original.indexOfFirst { it.key == entry.key }.let { if (it < 0) null else dayOfSlot(original, it) } }
          // 掴んだまま行が消えたら（ほかの操作で計画から外れた）、離したことにする（並びが掴んだままで止まらないように）。
          DisposableEffect(item.id) { onDispose { reorder.cancel(item.id, currentOriginal) } }
          ReorderableItem(reorderable, key = entry.key) { lifted ->
            PlanItemRow(
              item = item,
              number = numbers[item.id],
              visited = item.place?.placeId?.let { it in actuals.visitedPlaceIds } == true,
              visits = item.place?.placeId?.let { merged.visitsByPlace[it] }.orEmpty(),
              // 掴んで別の日に入っている間は出さない（元の日の天気なので）。
              forecast = shownForecasts[item.id].takeUnless { lifted && originalDay != null && day != originalDay },
              rowDay = day,
              sheetDayOf = sheetDayOf,
              stopColorOf = stopColorOf,
              color = planDayColor(day),
              lifted = lifted,
              movingToDay = day.takeIf { lifted && originalDay != null && it != originalDay },
              swipeEnabled = !reorderable.isAnyItemDragging,
              canMoveDay = !plan.isDayTrip,
              actions = actions,
              modifier = Modifier.graphicsLayer {
                if (lifted) {
                  scaleX = LIFTED_SCALE
                  scaleY = LIFTED_SCALE
                }
              },
              handleModifier = Modifier.draggableHandle(
                onDragStarted = {
                  reorder.start(item.id)
                  haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                },
                onDragStopped = { reorder.drop(currentOriginal)?.let { currentActions.onReorder(it) } },
              ),
              // 読み上げ（TalkBack）では「上へ移す」「下へ移す」で 1 つずつ動かす（見出しを越えれば別の日へ）。
              accessibilityActions = buildList {
                val min = if (slots.firstOrNull() is PlanSlotKey.Day) 1 else 0
                if (index > min) {
                  add(
                    CustomAccessibilityAction("上へ移す") {
                      scope.launch { currentActions.onReorder(orderOf(moveSlot(slots, index, index - 1))) }
                      true
                    },
                  )
                }
                if (index in 0 until slots.lastIndex) {
                  add(
                    CustomAccessibilityAction("下へ移す") {
                      scope.launch { currentActions.onReorder(orderOf(moveSlot(slots, index, index + 1))) }
                      true
                    },
                  )
                }
              },
            )
          }
        }
      }
    }
    // 実際のお出掛け（結び付いた経路）。行の後ろに置く（計画の中身の並べ替えとは別のもの）。
    item(key = "actualsHeader") {
      ActualsHeader(count = actuals.linked.size, onLinkTracks = actions.onLinkTracks)
    }
    if (actuals.linked.isEmpty()) {
      item(key = "actualsEmpty") {
        EmptyDayLine("記録を始めるときに選ぶか、経路を結び付けると出ます")
      }
    }
    items(actuals.linked, key = { "track:${it.track.id}" }) { linked ->
      LinkedTrackRow(
        linked = linked,
        recording = linked.track.id == actuals.recordingTrackId,
        color = trackColorOf(linked.track),
        liveDistanceMeters = liveDistanceMeters,
        onOpen = { actions.onFocusTrack(linked.track) },
        onOpenDetail = { actions.onOpenTrack(linked.track) },
        onUnlink = { actions.onUnlinkTrack(linked.track) },
      )
    }
  }
}

/** 要約に添える「行った N/M」（結び付いた経路があり、場所の行があるときだけ）。 */
internal fun visitedSummary(detail: PlanDetail, actuals: PlanActualsState): String? {
  val places = detail.items.mapNotNull { it.place?.placeId }
  if (places.isEmpty() || actuals.linked.isEmpty()) return null
  return "行った ${places.count { it in actuals.visitedPlaceIds }}/${places.size}"
}

/** 「実際のお出掛け N本」の見出し（右に「結び付ける」）。 */
@Composable
private fun ActualsHeader(count: Int, onLinkTracks: (() -> Unit)?) {
  Column(modifier = Modifier.padding(top = PathlySpacing.md)) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = SheetContentHorizontalPadding, end = PathlySpacing.xs)
        .testTag("planActualsHeader"),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "実際のお出掛け ${count}本",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f),
      )
      if (onLinkTracks != null) {
        TextButton(onClick = onLinkTracks, modifier = Modifier.testTag("planLinkTracks")) { Text("結び付ける") }
      } else {
        Spacer(modifier = Modifier.height(48.dp))
      }
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding), color = MaterialTheme.colorScheme.outlineVariant)
  }
}

/** シートに描く 1 行（見出し・行・空の日の案内）。 */
private sealed interface SheetEntry {
  val key: String

  /** 日の見出し。[addBefore] は上に添える前の日の「＋ 足す」（いちばん上の見出しでは null）。 */
  data class Header(val day: Int, val addBefore: Int? = null) : SheetEntry {
    override val key: String get() = PlanSlotKey.Day(day).key
  }

  data class Item(val itemId: Uuid) : SheetEntry {
    override val key: String get() = PlanSlotKey.Row(itemId).key
  }

  /** 最後の日（日帰りは全部）の終わりの「＋ 足す」。ほかの日のものは次の日の見出しに添える（[Header.addBefore]）。 */
  data class Add(val day: Int) : SheetEntry {
    override val key: String get() = addEntryKey(day, dayCount = day)
  }

  /** 計画に無い（予定外の）実際の立ち寄り。並べ替えでは掴めない（見出しと行の間に挟むだけ）。 */
  data class Actual(val stop: ActualStop) : SheetEntry {
    override val key: String get() = "actual:${stop.stop.id}:${stop.live}"
  }

  /** 計画の日に入らない予定外の立ち寄りの見出し。 */
  data object OutsideHeader : SheetEntry {
    override val key: String get() = "actualOutside"
  }
}

/** [day] 日目の「＋ 足す」が入っている一覧の行の鍵（足した後に、見えているかを確かめるため）。最後の日のほかは次の日の見出し。 */
internal fun addEntryKey(day: Int, dayCount: Int): String = if (day < dayCount) PlanSlotKey.Day(day + 1).key else "add:$day"

/**
 * 並びに、予定外の実際の立ち寄り（[merged]）と、日の終わりの「＋ 足す」を挟む。
 * 「＋」は日の最後の行・立ち寄りの後ろに置く。最後の日のほかは次の日の見出しに添え（[SheetEntry.Header.addBefore]）、
 * 最後の日（見出しの無い日帰りは全部）の後ろには 1 つ置く。
 */
private fun renderedEntries(slots: List<PlanSlotKey>, merged: MergedActuals = MergedActuals()): List<SheetEntry> = buildList {
  fun addActuals(key: String) = merged.unplannedAfter[key].orEmpty().forEach { add(SheetEntry.Actual(it)) }
  // 見出しの無い日帰りは、いちばん上が 1 日目の頭。
  if (slots.firstOrNull() !is PlanSlotKey.Day) addActuals(MergedActuals.dayStartKey(1))
  var day = 1
  slots.forEachIndexed { i, slot ->
    when (slot) {
      is PlanSlotKey.Day -> {
        add(SheetEntry.Header(slot.day, addBefore = day.takeIf { i > 0 }))
        day = slot.day
        addActuals(MergedActuals.dayStartKey(slot.day))
      }

      is PlanSlotKey.Row -> {
        add(SheetEntry.Item(slot.itemId))
        addActuals(MergedActuals.afterRowKey(slot.itemId))
      }
    }
  }
  add(SheetEntry.Add(day))
  if (merged.outside.isNotEmpty()) {
    add(SheetEntry.OutsideHeader)
    merged.outside.forEach { add(SheetEntry.Actual(it)) }
  }
}

/** 並びの [index] 番目が入っている日（見出しが無ければ 1 日目）。 */
private fun dayOfSlot(slots: List<PlanSlotKey>, index: Int): Int = slots.take(index + 1).filterIsInstance<PlanSlotKey.Day>().lastOrNull()?.day ?: 1

/** 並びどおりの、場所の行の日ごとの番号。 */
private fun placeNumbersOf(slots: List<PlanSlotKey>, items: Map<Uuid, PlanItemView>): Map<Uuid, Int> {
  val numbers = mutableMapOf<Uuid, Int>()
  var count = 0
  for (slot in slots) {
    when (slot) {
      is PlanSlotKey.Day -> count = 0
      is PlanSlotKey.Row -> if (items[slot.itemId]?.isPlace == true) numbers[slot.itemId] = ++count
    }
  }
  return numbers
}

@Composable
internal fun PlanSummaryHeader(
  summary: String,
  visited: String?,
  /** 押すと「日付と日数」を開く（読むだけの画面では null）。 */
  onSummaryClick: (() -> Unit)?,
  /** 計画のメモ。 */
  note: String? = null,
  /** 押すとメモのダイアログを開く。null ならメモの行を出さない（読むだけの画面）。 */
  onNoteClick: (() -> Unit)? = null,
  /** 「実際も見る」が今オンか（結び付いた経路が無ければ null で出さない）。 */
  showActuals: Boolean? = null,
  onToggleActuals: () -> Unit = {},
  /** 天気をどこかに出しているか（出典を添える）。 */
  showForecastCredit: Boolean = false,
) {
  Column(modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding)) {
    // 押すと「日付と日数」を開く（日付の印で押せると分かるように）。
    Row(
      modifier = Modifier
        .clip(MaterialTheme.shapes.small)
        .then(if (onSummaryClick != null) Modifier.clickable(onClickLabel = "日付と日数を変える", onClick = onSummaryClick) else Modifier)
        .padding(vertical = PathlySpacing.xs)
        .testTag("planSummary"),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(painterResource(R.drawable.ic_event_note), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(modifier = Modifier.width(PathlySpacing.sm))
      Text(
        text = summary,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false),
      )
      visited?.let {
        Spacer(modifier = Modifier.width(PathlySpacing.md))
        VisitedCount(text = it)
      }
    }
    if (showForecastCredit) WeatherCredit(testTag = "planForecastCredit")
    // 計画のメモは、それが付いている計画の要約の下に、書いた中身が見える形で出し、そこから書く（→ designs/ui-direction.md）。
    // 空なら、見出しの「名前を付ける」と同じく色を付けた「メモを書く」（→ ADR-0078 の ①）。
    if (onNoteClick != null) PlanNoteRow(note = note, onClick = onNoteClick)
    // 実際の立ち寄り・経路を、地図とシートの両方で出す・隠す（計画だけを見るとき）。ボタンの並びに入れると折り返すので、1 行に置く。
    if (showActuals != null) {
      FilterChip(
        selected = showActuals,
        onClick = onToggleActuals,
        label = { Text("実際も見る", maxLines = 1) },
        modifier = Modifier.testTag("planShowActuals"),
      )
    }
    Spacer(modifier = Modifier.height(PathlySpacing.sm))
  }
}

/** 要約の下の計画のメモ。長ければ 3 行で省略する。押すとメモのダイアログを開く。 */
@Composable
private fun PlanNoteRow(note: String?, onClick: () -> Unit) {
  val empty = note.isNullOrBlank()
  Text(
    text = if (empty) "メモを書く" else note.orEmpty(),
    style = MaterialTheme.typography.bodyMedium,
    color = if (empty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = PLAN_NOTE_MAX_LINES,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.small)
      .clickable(onClickLabel = if (empty) "メモを書く" else "メモを編集", onClick = onClick)
      .padding(vertical = PathlySpacing.xs)
      .testTag("planNote"),
  )
}

/** 要約の下の計画のメモを何行まで出すか。 */
private const val PLAN_NOTE_MAX_LINES = 3

/**
 * 日の終わりの「＋ 足す」。押すと足し方のメニュー（登録済みから選ぶ・検索して足す・地図で選ぶ・予定を足す）を出し、
 * どれもその日の末尾に足す（→ docs/specs/plans.md の「場所を足す」）。文字はその日の色。
 */
@Composable
private fun AddToDayRow(day: Int, label: String, color: Color, actions: PlanSheetActions) {
  Box(modifier = Modifier.padding(start = SheetContentHorizontalPadding + HandleWidth - PathlySpacing.md)) {
    var menuOpen by remember { mutableStateOf(false) }
    TextButton(
      onClick = { menuOpen = true },
      colors = ButtonDefaults.textButtonColors(contentColor = color),
      // 読み上げでは、どの日に足すかも言う（「足す」が日の数だけ並ぶため）。
      modifier = Modifier
        .semantics { contentDescription = label }
        .testTag("planAddToDay$day"),
    ) {
      Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(PathlySpacing.xs))
      Text("足す")
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
      AddPlaceMenuItem("登録済みの場所から選ぶ", R.drawable.ic_place, "planAddPlacesPick") {
        menuOpen = false
        actions.onPickPlaces(day)
      }
      AddPlaceMenuItem("検索して足す", R.drawable.ic_search, "planAddPlacesSearch") {
        menuOpen = false
        actions.onSearchPlace(day)
      }
      AddPlaceMenuItem("地図で選ぶ", R.drawable.ic_map, "planAddPlacesMap") {
        menuOpen = false
        actions.onPickOnMap(day)
      }
      HorizontalDivider()
      AddPlaceMenuItem("予定を足す", R.drawable.ic_edit, "planAddMemo") {
        menuOpen = false
        actions.onAddMemo(day)
      }
    }
  }
}

@Composable
private fun AddPlaceMenuItem(text: String, @DrawableRes icon: Int, tag: String, onClick: () -> Unit) {
  DropdownMenuItem(
    text = { Text(text) },
    leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp)) },
    onClick = onClick,
    modifier = Modifier.testTag(tag),
  )
}

/**
 * 日の見出し。左端の帯をその日の色にし、地図の線・マーカーと結び付ける。押すと地図にその日だけを出して寄せる。
 * 右の × でその日を消す（行は前の日の末尾へ）。
 */
@Composable
internal fun DayHeader(label: String, color: Color, selected: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)?) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .background(if (selected) color.copy(alpha = 0.10f) else Color.Transparent)
      .clickable(onClickLabel = "地図にこの日だけ出す", onClick = onClick)
      .padding(start = SheetContentHorizontalPadding, end = PathlySpacing.xs, top = PathlySpacing.xs)
      .testTag("planDayHeader"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .width(DayBarWidth)
        .height(20.dp)
        .clip(CircleShape)
        .background(color),
    )
    Spacer(modifier = Modifier.width(PathlySpacing.sm))
    Text(
      text = label,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.Bold,
      color = color,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (onRemove != null) {
      IconButton(onClick = onRemove, modifier = Modifier.testTag("planDayRemove")) {
        Icon(painterResource(R.drawable.ic_close), contentDescription = "${label}を消す", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
      }
    } else {
      // 読むだけの画面（版を見る）では消せない。高さは × のあるときにそろえる。
      Spacer(modifier = Modifier.height(48.dp))
    }
  }
  HorizontalDivider(modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun EmptyDayLine(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = SheetContentHorizontalPadding + HandleWidth, vertical = PathlySpacing.md),
  )
}

/**
 * 計画の 1 行。左から取っ手（⋮⋮）・番号の丸（場所の行。予定の行は小さな点）・名前と時刻とメモ・⋮。
 * 名前とメモは 1 行で省略する。
 */
@Composable
private fun PlanItemRow(
  item: PlanItemView,
  number: Int?,
  visited: Boolean,
  /** この場所への実際の立ち寄り（「実際も見る」の間だけ。着いた順）。 */
  visits: List<ActualStop>,
  /** この行に添える天気（添えない行は null）。 */
  forecast: PlanForecast?,
  /** 行が入っている日（別の日に行った立ち寄りに日付を添えるため）。 */
  rowDay: Int,
  sheetDayOf: (LocalDate?) -> Int?,
  stopColorOf: (ActualStop) -> Color,
  color: Color,
  lifted: Boolean,
  /** 掴んで元と違う日に入っている間の、移す先の日（それ以外は null）。 */
  movingToDay: Int?,
  /** 左払いで外せるか（どれかの行を掴んでいる間は false）。 */
  swipeEnabled: Boolean,
  canMoveDay: Boolean,
  actions: PlanSheetActions,
  handleModifier: Modifier,
  accessibilityActions: List<CustomAccessibilityAction>,
  modifier: Modifier = Modifier,
) {
  // 左へスワイプすると外す（確認は出さず、取り消しのスナックバーで戻せる）。掴んでいる間はスワイプしない。
  val dismissState = rememberSwipeToDismissBoxState()
  val currentItem by rememberUpdatedState(item)
  LaunchedEffect(dismissState.currentValue) {
    if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
      actions.onRemove(currentItem)
      dismissState.snapTo(SwipeToDismissBoxValue.Settled)
    }
  }
  SwipeToDismissBox(
    state = dismissState,
    enableDismissFromStartToEnd = false,
    // 掴んでいる間（どの行でも）は左払いの指の受け取りを止める。払える向き（止まる位置）のほうは変えない: 左払いが指を受け取っている
    // 最中に止まる位置が変わると、左払いが「動きの途中」のまま残り、次に触れた指を真っ先に取って取っ手で掴めなくなる（#326）。
    gesturesEnabled = swipeEnabled,
    backgroundContent = { SwipeRemoveBackground() },
    modifier = modifier.fillMaxWidth(),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      color = MaterialTheme.colorScheme.surface,
      shadowElevation = if (lifted) PathlyElevation.floating else 0.dp,
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { actions.onItemClick(item) }
          .semantics { customActions = accessibilityActions }
          .padding(start = SheetContentHorizontalPadding - PathlySpacing.sm, end = PathlySpacing.xs)
          .testTag("planItem:${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // 取っ手。ここに触れて縦に動かすと掴む（行のほかの所を縦に動かせばスクロール）。
        Box(
          modifier = handleModifier
            .size(width = HandleWidth, height = 48.dp)
            .semantics { contentDescription = "並べ替えの取っ手" }
            .testTag("planItemHandle:${item.id}"),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_drag_indicator),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
          )
        }
        if (item.isPlace && number != null) {
          PlanNumberBadge(number = number, color = color)
        } else {
          Box(modifier = Modifier.size(BadgeSize), contentAlignment = Alignment.Center) {
            Box(
              modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant),
            )
          }
        }
        Spacer(modifier = Modifier.width(PathlySpacing.md))
        Column(
          modifier = Modifier
            .weight(1f)
            .padding(vertical = PathlySpacing.sm),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              text = item.label,
              style = MaterialTheme.typography.bodyLarge,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            if (visited) {
              // 行った（結び付いた経路のどれかで立ち寄った）。
              Icon(
                painter = painterResource(R.drawable.ic_check_circle),
                contentDescription = "行った",
                tint = PathlyTheme.statusColors.visited,
                modifier = Modifier
                  .padding(start = PathlySpacing.xs)
                  .size(18.dp)
                  .testTag("planItemVisited:${item.id}"),
              )
            }
          }
          // 2 行目: 時刻と天気（どちらかだけのこともある）。
          val time = itemTimeLine(item)
          val timeText: @Composable (String) -> Unit = {
            Text(
              text = it,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          when {
            forecast == null -> time?.let { timeText(it) }
            time == null -> ForecastBadge(forecast, item.plannedTime)
            else -> WithForecast(forecast, item.plannedTime, gap = PathlySpacing.sm) { timeText(time) }
          }
          // 実際に立ち寄った時刻（地図と同じ番号）。別の日に行ったものは日付を添える。
          visits.take(MAX_VISIT_LINES).forEach { visit ->
            ActualVisitLine(actual = visit, color = stopColorOf(visit), showDate = sheetDayOf(visit.date) != rowDay)
          }
          if (visits.size > MAX_VISIT_LINES) {
            Text(
              text = "ほか ${visits.size - MAX_VISIT_LINES}回",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          item.note?.let {
            Text(
              text = it.lineSequence().first(),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        movingToDay?.let { MovingToDayLabel(day = it) }
        PlanItemMenu(item = item, canMoveDay = canMoveDay, actions = actions)
      }
    }
  }
}

/** 掴んだ行を別の日へ移している間に出す「→ N日目」（その日の色）。 */
@Composable
private fun MovingToDayLabel(day: Int) {
  Text(
    text = "→ ${day}日目",
    style = MaterialTheme.typography.labelLarge,
    fontWeight = FontWeight.Bold,
    color = planDayColor(day),
    maxLines = 1,
    modifier = Modifier
      .padding(start = PathlySpacing.sm)
      .testTag("planItemMovingTo:$day"),
  )
}

/**
 * 計画に無い（予定外の）実際の立ち寄りの行。計画の行の番号の列にそろえて番号の印を置き、名前と時刻と「予定外」を出す。
 * 押すと地図でその立ち寄りに寄せる。並べ替えでは掴めない。
 */
@Composable
private fun ActualStopRow(actual: ActualStop, color: Color, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClickLabel = "地図でこの立ち寄りに寄せる", onClick = onClick)
      .padding(start = SheetContentHorizontalPadding - PathlySpacing.sm + HandleWidth, end = SheetContentHorizontalPadding)
      .testTag("planActualStop:${actual.stop.id}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(modifier = Modifier.size(BadgeSize), contentAlignment = Alignment.Center) {
      ActualStopBadge(number = actual.number, color = color)
    }
    Spacer(modifier = Modifier.width(PathlySpacing.md))
    Column(modifier = Modifier.weight(1f).padding(vertical = PathlySpacing.sm)) {
      Text(
        text = actual.stop.place.displayName,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = actualStopTime(actual, withDate = false) + LIST_SEPARATOR + "予定外",
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = 1,
      )
    }
  }
}

/** 左へスワイプしている間に、行の下から見える「外す」。 */
@Composable
private fun SwipeRemoveBackground() {
  Row(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.errorContainer)
      .padding(horizontal = SheetContentHorizontalPadding),
    horizontalArrangement = Arrangement.End,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text("外す", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelLarge)
    Spacer(modifier = Modifier.width(PathlySpacing.sm))
    Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
  }
}

@Composable
private fun PlanItemMenu(item: PlanItemView, canMoveDay: Boolean, actions: PlanSheetActions) {
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("planItemMenu:${item.id}")) {
      Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "${item.label}の操作")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      DropdownMenuItem(text = { Text("編集") }, onClick = {
        open = false
        actions.onEdit(item)
      })
      if (canMoveDay) {
        DropdownMenuItem(text = { Text("別の日へ移す") }, onClick = {
          open = false
          actions.onMoveToDay(item)
        })
      }
      if (item.isPlace) {
        DropdownMenuItem(text = { Text("場所の詳細を開く") }, onClick = {
          open = false
          actions.onOpenPlace(item)
        })
      }
      HorizontalDivider()
      DropdownMenuItem(
        text = { Text("計画から外す", color = MaterialTheme.colorScheme.error) },
        onClick = {
          open = false
          actions.onRemove(item)
        },
      )
    }
  }
}

/** 「✓ 行った N/M」（要約の右）。 */
@Composable
private fun VisitedCount(text: String) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("planVisitedCount")) {
    Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = PathlyTheme.statusColors.visited, modifier = Modifier.size(18.dp))
    Spacer(modifier = Modifier.width(PathlySpacing.xxs))
    Text(text = text, style = MaterialTheme.typography.titleSmall, color = PathlyTheme.statusColors.visited, maxLines = 1)
  }
}

/** 番号の丸（地図のマーカーと同じ色・同じ番号）。 */
@Composable
internal fun PlanNumberBadge(number: Int, color: Color, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .size(BadgeSize)
      .clip(CircleShape)
      .background(color),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = "$number",
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.Bold,
      color = PathlyMapColors.OnMarker,
      maxLines = 1,
    )
  }
}

internal val BadgeSize = 28.dp
private const val MAX_VISIT_LINES = 2
internal val HandleWidth = 32.dp
private val DayBarWidth = 6.dp

// 端での送り: 掴んだ取っ手が一覧の端からこの帯に入ったら送る。
private val AutoScrollEdge = 48.dp

// 端での送りの速さの基準。ライブラリは端に寄せるほど（帯の入口の 0 倍から端の 5 倍まで）速くするので、寄せ始めはいちばん速くて 300dp/秒
// （1 行の行で 6 つほど）。寄せ続けると 1.5 秒かけて 4 倍（1200dp/秒）まで速める（EdgeScrollAcceleration）。
private val AutoScrollSpeedPerSecond = 60.dp
private const val LIFTED_SCALE = 1.02f
