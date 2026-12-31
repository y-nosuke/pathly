package com.pathly.domain.plan

import kotlin.uuid.Uuid

/** 行の並び（何日目の何番目か）。並べ替え・日数の変更で行を動かすときの単位。 */
data class PlanSlot(val itemId: Uuid, val dayIndex: Int, val position: Int)

/**
 * 計画の行の並びを組み直す決まり（→ adr/0050）。行の並べ直しはここの 1 か所だけにある（→ adr/0094）。保存は呼び出し側。
 */
object PlanArrangement {

  /**
   * 行を日・順番で並べ、日ごとの順番を 0 から振り直す。同じ日・順番なら元の並び順（id には順番の意味を持たせない → adr/0077）。
   *
   * 計画の中身（[PlanContent]）と、画面・版の読み出しの行の両方で使う（行の型は [slotOf] と [place] で合わせる）。
   */
  fun <T> arrange(rows: List<T>, slotOf: (T) -> PlanSlot, place: (T, PlanSlot) -> T): List<T> {
    val ordered = rows.sortedWith(compareBy({ slotOf(it).dayIndex }, { slotOf(it).position }))
    val slots = renumber(ordered.map { row -> slotOf(row).let { it.itemId to it.dayIndex } })
    return ordered.zip(slots, place)
  }

  /**
   * 日数を [newDayCount] にしたときの並び。**消える日の行は、新しい最後の日の末尾へ、元の順（日・順番）で移す**。
   * 残る日の行は動かさない。返すのは、日か順番が変わる行だけ。
   */
  fun shrink(slots: List<PlanSlot>, newDayCount: Int): List<PlanSlot> {
    require(newDayCount >= 1) { "dayCount must be >= 1" }
    val overflow = slots.filter { it.dayIndex > newDayCount }.sortedWith(compareBy({ it.dayIndex }, { it.position }))
    if (overflow.isEmpty()) return emptyList()
    val lastDayEnd = endOf(slots, newDayCount)
    return overflow.mapIndexed { index, slot -> slot.copy(dayIndex = newDayCount, position = lastDayEnd + index) }
  }

  /** [day] 日目の末尾の次の順番（行が無ければ 0）。 */
  fun endOf(slots: List<PlanSlot>, day: Int): Int = slots.filter { it.dayIndex == day }.maxOfOrNull { it.position + 1 } ?: 0

  /** 日数を [newDayCount] にしたとき、消える日から移る行の数（確認の文言用）。 */
  fun movedByShrink(slots: List<PlanSlot>, newDayCount: Int): Int = slots.count { it.dayIndex > newDayCount }

  /**
   * 画面で並べ替えた結果（上から順の行の id と、その行が入った日）から、日ごとの順番を振り直す。
   */
  fun renumber(order: List<Pair<Uuid, Int>>): List<PlanSlot> {
    val counters = mutableMapOf<Int, Int>()
    return order.map { (itemId, day) ->
      val position = counters.getOrDefault(day, 0)
      counters[day] = position + 1
      PlanSlot(itemId, day, position)
    }
  }
}
