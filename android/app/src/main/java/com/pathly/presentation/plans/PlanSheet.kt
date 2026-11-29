package com.pathly.presentation.plans

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.zIndex
import com.pathly.R
import com.pathly.domain.model.GpsTrack
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanItem
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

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
  /** 日の見出しを押した（地図にその日だけ出して寄せる）。 */
  val onDayClick: (Int) -> Unit,
  /** 日の見出しの ×（その日を消し、行は前の日の末尾へ）。 */
  val onRemoveDay: (Int) -> Unit,
  /** 行のタップ（場所の行は地図をその場所へ寄せ、予定の行は編集を開く）。 */
  val onItemClick: (PlanItem) -> Unit,
  val onEdit: (PlanItem) -> Unit,
  val onMoveToDay: (PlanItem) -> Unit,
  val onOpenPlace: (PlanItem) -> Unit,
  val onRemove: (PlanItem) -> Unit,
  /** 並べ替えた結果（上から順の行の id・入った日）。 */
  val onReorder: (List<Pair<Long, Int>>) -> Unit,
  /** 「実際のお出掛け」の行の ⋮「経路の詳細を開く」。 */
  val onOpenTrack: (GpsTrack) -> Unit = {},
  /** 「実際のお出掛け」の行を押した（地図でその経路に寄せる）。 */
  val onFocusTrack: (GpsTrack) -> Unit = {},
  /** 実際の立ち寄りの行を押した（地図でその立ち寄りに寄せる）。 */
  val onStopClick: (ActualStop) -> Unit = {},
  /** 「実際も見る」の切り替え（地図とシートの両方）。 */
  val onToggleActuals: () -> Unit = {},
  /** 手の結び付きを外す。 */
  val onUnlinkTrack: (GpsTrack) -> Unit = {},
  /** 「経路を結び付ける」（一度も保存していない計画では null）。 */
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
  trackColorOf: (GpsTrack) -> Color = { PathlyMapColors.PlanActualTrack },
  /** 「実際も見る」（計画の行に実際の立ち寄りを添え、予定外の立ち寄りを挟む）。 */
  showActuals: Boolean = false,
  /** 地図に出している実際の立ち寄り（日ごとの番号つき）。 */
  actualStops: List<ActualStop> = emptyList(),
  /** 立ち寄りの日付が計画の何日目か（日付の無い日帰りは 1、計画の日に入らなければ null）。 */
  sheetDayOf: (LocalDate?) -> Int? = { null },
  /** 立ち寄りの印の色（地図と同じ）。 */
  stopColorOf: (ActualStop) -> Color = { PathlyMapColors.PlanActualTrack },
) {
  val plan = detail.plan
  val original = remember(detail) { slotsOf(detail) }
  val reorder = remember(listState) { PlanReorderState(listState) }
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

  // 掴んだ行を一覧の上端・下端へ寄せている間は、一覧を送る。速さは端に寄せるほど速く、時間で決める（描画の速さに依らない）。
  LaunchedEffect(reorder) {
    snapshotFlow { reorder.dragging }.collect { dragging ->
      if (dragging == null) return@collect
      val edge = with(density) { AutoScrollEdge.toPx() }
      val maxSpeed = with(density) { AutoScrollMaxSpeedPerSecond.toPx() }
      var last: Long? = null
      while (reorder.dragging == dragging) {
        // 送らない間はフレームを待たない（離すか、端へ寄せるまで待つ）。
        if (reorder.autoScrollVelocity(edge, maxSpeed) == 0f) {
          last = null
          snapshotFlow { reorder.dragging != dragging || reorder.autoScrollVelocity(edge, maxSpeed) != 0f }.first { it }
          continue
        }
        val now = withFrameNanos { it }
        // 描画が止まった後の 1 回で大きく飛ばさないよう、1 回に進める時間は抑える。
        val seconds = last?.let { ((now - it) / 1_000_000_000f).coerceAtMost(MAX_SCROLL_FRAME_SECONDS) } ?: 0f
        last = now
        val delta = reorder.autoScrollVelocity(edge, maxSpeed) * seconds
        if (delta != 0f) {
          listState.scrollBy(delta)
          reorder.onScrolled()
        }
      }
    }
  }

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
  ) {
    item(key = "summary") {
      PlanSummaryHeader(
        summary = planDateSummary(plan),
        visited = visitedSummary(detail, actuals),
        onSummaryClick = actions.onSummaryClick,
        // 結び付いた経路があるときだけ「実際も見る」を出す。
        showActuals = showActuals.takeIf { actuals.savedLinked.isNotEmpty() },
        onToggleActuals = actions.onToggleActuals,
      )
    }
    items(rendered, key = { it.key }) { entry ->
      when (entry) {
        is SheetEntry.Header -> DayHeader(
          label = dayLabel(plan, entry.day),
          color = planDayColor(entry.day),
          selected = entry.day == selectedDay,
          onClick = { actions.onDayClick(entry.day) },
          onRemove = { actions.onRemoveDay(entry.day) },
        )

        is SheetEntry.Add -> AddToDayRow(
          day = entry.day,
          label = if (plan.isDayTrip) "この計画に足す" else "${dayLabel(plan, entry.day)}に足す",
          color = planDayColor(entry.day),
          actions = actions,
        )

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
          val lifted = reorder.dragging == item.id
          val day = dayOfSlot(slots, index)
          // 掴んで元と違う日に入っている間は、移す先の日を行に出す。
          val originalDay = remember(original, entry.key) { original.indexOfFirst { it.key == entry.key }.let { if (it < 0) null else dayOfSlot(original, it) } }
          PlanItemRow(
            item = item,
            number = numbers[item.id],
            visited = item.place?.placeId?.let { it in actuals.visitedPlaceIds } == true,
            visits = item.place?.placeId?.let { merged.visitsByPlace[it] }.orEmpty(),
            rowDay = day,
            sheetDayOf = sheetDayOf,
            stopColorOf = stopColorOf,
            color = planDayColor(day),
            lifted = lifted,
            movingToDay = day.takeIf { lifted && originalDay != null && it != originalDay },
            canMoveDay = !plan.isDayTrip,
            actions = actions,
            modifier = Modifier
              .zIndex(if (lifted) 1f else 0f)
              .graphicsLayer {
                if (lifted) {
                  translationY = reorder.offset
                  scaleX = LIFTED_SCALE
                  scaleY = LIFTED_SCALE
                }
              }
              .then(if (lifted) Modifier else Modifier.animateItem()),
            handleModifier = Modifier.pointerInput(item.id, reorder) {
              var holding = false
              detectVerticalDragGestures(
                onDragStart = {
                  holding = reorder.start(item.id)
                  if (holding) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                },
                onVerticalDrag = { change, amount ->
                  change.consume()
                  if (holding) reorder.dragBy(amount)
                },
                onDragEnd = {
                  if (holding) reorder.drop(currentOriginal)?.let { currentActions.onReorder(it) }
                  holding = false
                },
                onDragCancel = {
                  if (holding) reorder.drop(currentOriginal)?.let { currentActions.onReorder(it) }
                  holding = false
                },
              )
            },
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
    // 実際のお出掛け（結び付いた経路）。行の後ろに置く（計画の中身の並べ替えとは別のもの）。
    item(key = "actualsHeader") {
      ActualsHeader(count = actuals.linked.size, onLinkTracks = actions.onLinkTracks)
    }
    if (actuals.linked.isEmpty()) {
      item(key = "actualsEmpty") {
        EmptyDayLine(
          // 一度も保存していない計画には、まだ結び付けられない。
          if (actions.onLinkTracks == null) "保存すると経路を結び付けられます" else "記録を始めるときに選ぶか、経路を結び付けると出ます",
        )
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
        text = "実際のお出掛け $count 本",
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

  data class Header(val day: Int) : SheetEntry {
    override val key: String get() = PlanSlotKey.Day(day).key
  }

  data class Item(val itemId: Long) : SheetEntry {
    override val key: String get() = PlanSlotKey.Row(itemId).key
  }

  /** 日の終わりの「＋ 足す」（行の無い日はこれだけ。掴んだ行をその日へ落とせることも分かる）。 */
  data class Add(val day: Int) : SheetEntry {
    override val key: String get() = addEntryKey(day)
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

/** 日の終わりの「＋ 足す」の一覧の鍵（足した後に、見えているかを確かめるため）。 */
internal fun addEntryKey(day: Int): String = "add:$day"

/**
 * 並びに、予定外の実際の立ち寄り（[merged]）と、日の終わりの「＋ 足す」を挟む。
 * 「＋」は日の最後の行・立ち寄りの後ろに置く（見出しの無い日帰りは、全部の後ろに 1 つ）。
 */
private fun renderedEntries(slots: List<PlanSlotKey>, merged: MergedActuals = MergedActuals()): List<SheetEntry> = buildList {
  fun addActuals(key: String) = merged.unplannedAfter[key].orEmpty().forEach { add(SheetEntry.Actual(it)) }
  // 見出しの無い日帰りは、いちばん上が 1 日目の頭。
  if (slots.firstOrNull() !is PlanSlotKey.Day) addActuals(MergedActuals.dayStartKey(1))
  var day = 1
  slots.forEachIndexed { i, slot ->
    when (slot) {
      is PlanSlotKey.Day -> {
        if (i > 0) add(SheetEntry.Add(day))
        day = slot.day
        add(SheetEntry.Header(slot.day))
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
private fun placeNumbersOf(slots: List<PlanSlotKey>, items: Map<Long, PlanItem>): Map<Long, Int> {
  val numbers = mutableMapOf<Long, Int>()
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
private fun PlanSummaryHeader(
  summary: String,
  visited: String?,
  onSummaryClick: () -> Unit,
  /** 「実際も見る」が今オンか（結び付いた経路が無ければ null で出さない）。 */
  showActuals: Boolean? = null,
  onToggleActuals: () -> Unit = {},
) {
  Column(modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding)) {
    // 押すと「日付と日数」を開く（日付の印で押せると分かるように）。
    Row(
      modifier = Modifier
        .clip(MaterialTheme.shapes.small)
        .clickable(onClickLabel = "日付と日数を変える", onClick = onSummaryClick)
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
private fun DayHeader(label: String, color: Color, selected: Boolean, onClick: () -> Unit, onRemove: () -> Unit) {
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
    IconButton(onClick = onRemove, modifier = Modifier.testTag("planDayRemove")) {
      Icon(painterResource(R.drawable.ic_close), contentDescription = "${label}を消す", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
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
  item: PlanItem,
  number: Int?,
  visited: Boolean,
  /** この場所への実際の立ち寄り（「実際も見る」の間だけ。着いた順）。 */
  visits: List<ActualStop>,
  /** 行が入っている日（別の日に行った立ち寄りに日付を添えるため）。 */
  rowDay: Int,
  sheetDayOf: (LocalDate?) -> Int?,
  stopColorOf: (ActualStop) -> Color,
  color: Color,
  lifted: Boolean,
  /** 掴んで元と違う日に入っている間の、移す先の日（それ以外は null）。 */
  movingToDay: Int?,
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
    enableDismissFromEndToStart = !lifted,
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
          itemTimeLine(item)?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
          }
          // 実際に立ち寄った時刻（地図と同じ番号）。別の日に行ったものは日付を添える。
          visits.take(MAX_VISIT_LINES).forEach { visit ->
            ActualVisitLine(actual = visit, color = stopColorOf(visit), showDate = sheetDayOf(visit.date) != rowDay)
          }
          if (visits.size > MAX_VISIT_LINES) {
            Text(
              text = "ほか ${visits.size - MAX_VISIT_LINES} 回",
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
        text = actualStopTime(actual, withDate = false) + "・予定外",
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
private fun PlanItemMenu(item: PlanItem, canMoveDay: Boolean, actions: PlanSheetActions) {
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

private val BadgeSize = 28.dp
private const val MAX_VISIT_LINES = 2
private val HandleWidth = 32.dp
private val DayBarWidth = 6.dp

// 端での送り: 行の中心が端からこの帯に入ったら送る。端に寄せきったときの速さ（1 秒あたり。1 行の行で 6 つほど）。
private val AutoScrollEdge = 64.dp
private val AutoScrollMaxSpeedPerSecond = 300.dp
private const val MAX_SCROLL_FRAME_SECONDS = 0.05f
private const val LIFTED_SCALE = 1.02f
