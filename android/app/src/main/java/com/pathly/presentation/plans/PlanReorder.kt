package com.pathly.presentation.plans

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pathly.domain.model.PlanDetail

/** シートの並びの 1 つ。日の見出し（日帰りでは出さない）か行。 */
internal sealed interface PlanSlotKey {
  val key: String

  data class Day(val day: Int) : PlanSlotKey {
    override val key: String get() = "day:$day"
  }

  data class Row(val itemId: Long) : PlanSlotKey {
    override val key: String get() = "item:$itemId"
  }
}

/** [detail] の並び（日の見出しと行）。日帰りなら見出しを入れない。 */
internal fun slotsOf(detail: PlanDetail): List<PlanSlotKey> = buildList {
  val dayTrip = detail.plan.isDayTrip
  for (day in 1..detail.plan.dayCount) {
    if (!dayTrip) add(PlanSlotKey.Day(day))
    detail.itemsOn(day).forEach { add(PlanSlotKey.Row(it.id)) }
  }
  // 日数より後の日に残った行（ふつうは無い）も落とさない。
  detail.items.filter { it.dayIndex > detail.plan.dayCount }.forEach { add(PlanSlotKey.Row(it.id)) }
}

/** 並び（見出しと行）から、上から順の（行の id・その行が入った日）。見出しの無い日帰りは 1 日目。 */
internal fun orderOf(slots: List<PlanSlotKey>): List<Pair<Long, Int>> {
  var day = 1
  return slots.mapNotNull { slot ->
    when (slot) {
      is PlanSlotKey.Day -> {
        day = slot.day
        null
      }

      is PlanSlotKey.Row -> slot.itemId to day
    }
  }
}

/** [slots] の [from] 番目（行）を [to] 番目へ移した並び。見出しより上（いちばん上の見出しの前）へは出さない。 */
internal fun moveSlot(slots: List<PlanSlotKey>, from: Int, to: Int): List<PlanSlotKey> {
  val min = if (slots.firstOrNull() is PlanSlotKey.Day) 1 else 0
  val target = to.coerceIn(min, slots.lastIndex)
  if (from == target) return slots
  return slots.toMutableList().apply { add(target, removeAt(from)) }
}

/**
 * 端での送りの速さ（px/秒。下へ送るなら正、上へなら負、送らないなら 0）。
 *
 * 掴んだ行の中心が一覧の端から [edge] の帯に入ったら送り、端に寄せるほど速くする（帯の入口でほぼ 0、端で [maxSpeed]）。
 * 速さは寄せた割合の 2 乗（浅く寄せている間はゆっくり送り、行の間に合わせやすくする）。
 * 掴んだ所が初めから帯の中なら、帯の入口の代わりに掴んだ所から数える（掴んで少し動かしただけで速く送らない）。
 * 掴んだ所よりその向きへ動かしていなければ送らない。
 */
internal fun autoScrollVelocity(
  center: Float,
  grabCenter: Float,
  viewportStart: Float,
  viewportEnd: Float,
  edge: Float,
  maxSpeed: Float,
): Float {
  // 掴んだ所が端のすぐ近くでも、帯の半分は速さを上げる余地を残す。
  val minRange = edge / 2f
  val downFrom = maxOf(viewportEnd - edge, grabCenter)
  if (center > downFrom) {
    val range = maxOf(viewportEnd - downFrom, minRange)
    return maxSpeed * easeIn((center - downFrom) / range)
  }
  val upFrom = minOf(viewportStart + edge, grabCenter)
  if (center < upFrom) {
    val range = maxOf(upFrom - viewportStart, minRange)
    return -maxSpeed * easeIn((upFrom - center) / range)
  }
  return 0f
}

private fun easeIn(fraction: Float): Float = fraction.coerceAtMost(1f).let { it * it }

/**
 * 計画の行を取っ手で掴んで並べ替える間の状態（→ adr/0051。動きは地名のチップ adr/0047 に揃える）。
 *
 * 掴んだ行を指に付けて動かし、ほかの行や日の見出しの中ほどを越えたら並び（[slots]）の中で入れ替える。
 * 見出しを越えればその日へ移る。並びは画面の中だけで、離したときに [orderOf] で保存の形にする。
 *
 * 掴んだ行を描く所は、一覧の表示範囲の中の位置（[draggedTop]。指の動きの分だけ動き、一覧を送っても変わらない）で持つ。
 * 入れ替えで行の並びの位置が変わっても、ずらす量（[offset]）を毎回そこから求めるので、指から離れない
 * （間に「＋ 足す」の行や実際の立ち寄りの行が挟まっても同じ）。
 */
internal class PlanReorderState(private val listState: LazyListState) {
  /** 画面に出している並び。掴んでいない間は計画のとおり。 */
  var slots: List<PlanSlotKey> by mutableStateOf(emptyList())

  /** 掴んでいる行（掴んでいなければ null）。 */
  var dragging: Long? by mutableStateOf(null)
    private set

  // 掴んだ行の上端を描く所（一覧の表示範囲の中の px）。
  private var draggedTop by mutableFloatStateOf(0f)

  // 掴んだときの行の中心（端での送りを、掴んだ所から数えるため）と行の高さ。
  private var grabCenter = 0f
  private var draggedSize = 0

  // 入れ替えた後、一覧が新しい並びで描き直される（掴んだ行の並びの番号が変わる）までは次の入れ替えをしない（二重に動かさない）。
  private var awaitingIndex: Int? = null

  /** 掴んだ行の、今の並びの位置からずらして描く量（px）。描くときに読む（並びが描き直されたらすぐ追い付く）。 */
  val offset: Float
    get() {
      if (dragging == null) return 0f
      val info = draggedInfo() ?: return 0f
      return draggedTop - info.offset
    }

  /** 計画が変わった（保存し終えた・別の端末の操作）。掴んでいない間だけ並びを入れ直す。 */
  fun sync(newSlots: List<PlanSlotKey>) {
    if (dragging == null) slots = newSlots
  }

  fun start(itemId: Long): Boolean {
    if (dragging != null) return false
    val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == PlanSlotKey.Row(itemId).key } ?: return false
    dragging = itemId
    draggedTop = info.offset.toFloat()
    draggedSize = info.size
    grabCenter = info.offset + info.size / 2f
    awaitingIndex = null
    return true
  }

  /** 指の動きの分だけ動かし、越えた行・見出しと入れ替える。 */
  fun dragBy(dy: Float) {
    if (dragging == null) return
    draggedTop += dy
    swapIfPassed()
  }

  /** 一覧を送った（端での送り）。指の下の行は表示範囲の中で動かないので、越えた行・見出しとの入れ替えだけを見る。 */
  fun onScrolled() {
    if (dragging == null) return
    swapIfPassed()
  }

  /**
   * 端での送りの速さ（px/秒。[autoScrollVelocity]）。掴んでいなければ 0。
   * 掴んだ行が一覧の表示範囲から外れたら（入れ替えられる行が無いまま長く送った）送らない。送り続けると行が消え、入れ替えもできなくなる。
   */
  fun autoScrollVelocity(edge: Float, maxSpeed: Float): Float {
    if (dragging == null || draggedInfo() == null) return 0f
    val info = listState.layoutInfo
    return autoScrollVelocity(
      center = draggedTop + draggedSize / 2f,
      grabCenter = grabCenter,
      viewportStart = info.viewportStartOffset.toFloat(),
      viewportEnd = info.viewportEndOffset.toFloat(),
      edge = edge,
      maxSpeed = maxSpeed,
    )
  }

  /** 離した。並びが変わったなら保存の形（[orderOf]）を返す。 */
  fun drop(original: List<PlanSlotKey>): List<Pair<Long, Int>>? {
    if (dragging == null) return null
    dragging = null
    awaitingIndex = null
    return if (slots == original) null else orderOf(slots)
  }

  private fun draggedInfo(): LazyListItemInfo? {
    val id = dragging ?: return null
    val key = PlanSlotKey.Row(id).key
    return listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
  }

  private fun swapIfPassed() {
    val id = dragging ?: return
    val dragged = draggedInfo() ?: return
    val draggedKey = PlanSlotKey.Row(id).key
    if (awaitingIndex != null) {
      if (awaitingIndex != dragged.index) awaitingIndex = null else return
    }
    val top = draggedTop
    val bottom = top + dragged.size
    val visible = listState.layoutInfo.visibleItemsInfo
    // 下へ動かすときは行の下端が、上へ動かすときは上端が、隣の行・見出しの中ほどを越えたら入れ替える。
    val below = visible.firstOrNull { it.index > dragged.index && it.isSlot() && it.key != draggedKey && bottom > it.offset + it.size / 2f }
      ?.takeIf { candidate -> visible.none { it.index in (dragged.index + 1) until candidate.index && it.isSlot() } }
    val above = visible.lastOrNull { it.index < dragged.index && it.isSlot() && top < it.offset + it.size / 2f }
      ?.takeIf { candidate -> visible.none { it.index in (candidate.index + 1) until dragged.index && it.isSlot() } }
    val target = below ?: above ?: return
    val from = slots.indexOfFirst { it.key == draggedKey }
    val to = slots.indexOfFirst { it.key == target.key }
    if (from < 0 || to < 0) return
    val moved = moveSlot(slots, from, to)
    if (moved == slots) return
    awaitingIndex = dragged.index
    // 一覧は、一番上に見えている行の key で位置を保つ。その行が掴んだ行や入れ替えた相手だと、並びを変えたときに一覧ごと
    // その行を追って大きく動いてしまう（シートの上端へ寄せたとき）。入れ替えでは位置を番号のまま留め、並びだけを変える。
    listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    slots = moved
  }

  private fun LazyListItemInfo.isSlot(): Boolean = (key as? String)?.let { it.startsWith("day:") || it.startsWith("item:") } == true
}
