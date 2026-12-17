package com.pathly.presentation.plans

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pathly.domain.query.PlanDetail
import com.pathly.util.Logger
import kotlin.uuid.Uuid

/** 並べ替えの記録（開発版だけ。行の id と並びの番号だけを出す）。 */
internal val reorderLogger = Logger("PlanReorder")

/** シートの並びの 1 つ。日の見出し（日帰りでは出さない）か行。 */
internal sealed interface PlanSlotKey {
  val key: String

  data class Day(val day: Int) : PlanSlotKey {
    override val key: String get() = "day:$day"
  }

  data class Row(val itemId: Uuid) : PlanSlotKey {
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
internal fun orderOf(slots: List<PlanSlotKey>): List<Pair<Uuid, Int>> {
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
 * 端での送りを、端に寄せ続けている時間で速める（よくある加速。離れた日へ運ぶときに長く待たせない）。
 * 送りの速さを求めるたびに [factor] を呼ぶ。少し（[gapMillis]）間が空いたら、寄せ直したとみなして初めの速さに戻す。
 * 寄せ始めは 1 倍で、[rampMillis] かけて [maxFactor] 倍まで上げる（初めはゆっくりで、行の間に合わせやすい）。
 */
internal class EdgeScrollAcceleration(
  private val clock: () -> Long,
  private val rampMillis: Long = 1_500,
  private val maxFactor: Float = 4f,
  private val gapMillis: Long = 250,
) {
  private var startedAt = 0L
  private var lastAt: Long? = null

  fun factor(): Float {
    val now = clock()
    if (lastAt.let { it == null || now - it > gapMillis }) startedAt = now
    lastAt = now
    val ramp = ((now - startedAt).toFloat() / rampMillis).coerceIn(0f, 1f)
    return 1f + (maxFactor - 1f) * ramp * ramp
  }
}

/**
 * 計画の行を取っ手で掴んで並べ替える間の状態（→ adr/0051）。
 *
 * 指への追従・端での送り・入れ替えの見極めは並べ替えのライブラリ（Reorderable）が受け持ち、ここは並び（[slots]）だけを持つ。
 * 行が日の見出しと入れ替われば、その日へ移る。並びは画面の中だけで、離したときに [orderOf] で保存の形にする。
 */
internal class PlanReorderState {
  /** 画面に出している並び。掴んでいない間は計画のとおり。 */
  var slots: List<PlanSlotKey> by mutableStateOf(emptyList())

  /** 掴んでいる行（掴んでいなければ null）。 */
  var dragging: Uuid? by mutableStateOf(null)
    private set

  /** 計画が変わった（保存し終えた・別の端末の操作）。掴んでいない間だけ並びを入れ直す。 */
  fun sync(newSlots: List<PlanSlotKey>) {
    if (dragging == null) slots = newSlots
  }

  fun start(itemId: Uuid) {
    reorderLogger.d("start item=$itemId at=${slots.indexOfFirst { it == PlanSlotKey.Row(itemId) }} held=$dragging")
    if (dragging == null) dragging = itemId
  }

  /** 掴んだ行（[fromKey]）が、ほかの行・日の見出し（[toKey]）の位置へ動いた。 */
  fun move(fromKey: Any?, toKey: Any?) {
    if (dragging == null) return
    val from = slots.indexOfFirst { it.key == fromKey }
    val to = slots.indexOfFirst { it.key == toKey }
    if (from < 0 || to < 0) return
    slots = moveSlot(slots, from, to)
  }

  /** 離した。並びが変わったなら保存の形（[orderOf]）を返す。 */
  fun drop(original: List<PlanSlotKey>): List<Pair<Uuid, Int>>? {
    reorderLogger.d("drop held=$dragging at=${dragging?.let { held -> slots.indexOfFirst { it == PlanSlotKey.Row(held) } }} changed=${slots != original}")
    if (dragging == null) return null
    dragging = null
    return if (slots == original) null else orderOf(slots)
  }

  /** 掴んだ行が離す前に消えた（計画から外れた）。保存はせず、計画の並びに戻す。 */
  fun cancel(itemId: Uuid, original: List<PlanSlotKey>) {
    if (dragging != itemId) return
    reorderLogger.d("cancel item=$itemId (row left the plan while held)")
    dragging = null
    slots = original
  }
}
