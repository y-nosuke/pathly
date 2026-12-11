package com.pathly.domain.plan

import com.pathly.domain.model.PlanArrangement
import com.pathly.domain.model.PlanSlot
import com.pathly.domain.shared.PlaceId
import java.time.LocalDate

/**
 * 計画の中身（題名・メモ・日付・日数・行）。計画の集約（[Plan]）と下書き（[PlanDraft]）が持つ。
 *
 * 日は「1日目・2日目…」で持ち、[startDate] があれば日付はそこから求める（null は日付なし）。
 */
data class PlanContent(
  val title: String,
  val note: String?,
  val startDate: LocalDate?,
  /** 1 以上（1 は日帰り）。 */
  val dayCount: Int,
  /** 行（日・順番どおり）。 */
  val items: List<PlanItem>,
) {

  /**
   * 計画の決まり（→ docs/specs/plans.md・adr/0050）を当てた中身。
   *
   * - 日数は 1 以上。
   * - 日数より後の日の行は、最後の日の末尾へ元の順で移す（[PlanArrangement.shrink]。画面の「日付と日数」と同じ決まり）。
   * - 日・順番で並べ、日ごとの順番を 0 から振り直す。
   */
  fun arranged(): PlanContent {
    val days = dayCount.coerceAtLeast(1)
    val slots = items.mapIndexed { index, item -> PlanSlot(index.toLong(), item.dayIndex.coerceAtLeast(1), item.position) }
    val moved = PlanArrangement.shrink(slots, days).associateBy { it.itemId }
    val placed = slots.map { moved[it.itemId] ?: it }
    val ordered = placed.sortedWith(compareBy({ it.dayIndex }, { it.position }, { it.itemId }))
    val counters = mutableMapOf<Int, Int>()
    val arrangedItems = ordered.map { slot ->
      val position = counters.getOrDefault(slot.dayIndex, 0)
      counters[slot.dayIndex] = position + 1
      items[slot.itemId.toInt()].copy(dayIndex = slot.dayIndex, position = position)
    }
    return copy(dayCount = days, items = arrangedItems)
  }

  /** 中身が同じか（行の id は見ない）。 */
  fun sameAs(other: PlanContent): Boolean = copy(items = items.map { it.copy(id = null) }) == other.copy(items = other.items.map { it.copy(id = null) })
}

/**
 * 計画の行（`plan_items` の 1 行）。計画の集約の中のエンティティ。[placeId] があれば場所の行、null なら予定の行（内容は [title]）。
 *
 * 画面の読み出しの `com.pathly.domain.model.PlanItem`（場所の名前・座標入り）とは別物。場所は id でしか持たない。
 *
 * @property id 行の id。まだ保存していない（いま足した）行は null。
 * @property plannedTime 着く時刻（0 時からの分）。
 * @property stayMinutes 滞在の目安（分）。
 */
data class PlanItem(
  val id: Long?,
  val dayIndex: Int,
  val position: Int,
  val placeId: PlaceId?,
  val title: String?,
  val note: String?,
  val plannedTime: Int?,
  val stayMinutes: Int?,
)
