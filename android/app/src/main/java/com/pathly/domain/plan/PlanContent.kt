package com.pathly.domain.plan

import com.pathly.domain.shared.PlaceId
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 計画の中身（題名・メモ・日付・日数・行）。計画の集約（[Plan]）と下書き（[PlanDraft]）が持ち、
 * 画面で編集している間の中身もこの型（編集の操作は `PlanContentEdits.kt` → adr/0094）。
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
    val placed = items.map { item -> item.copy(dayIndex = item.dayIndex.coerceAtLeast(1)) }
    val moved = PlanArrangement.shrink(placed.map { it.slot }, days).associateBy { it.itemId }
    val arranged = PlanArrangement.arrange(placed, { moved[it.id] ?: it.slot }, PlanItem::at)
    return copy(dayCount = days, items = arranged)
  }

  /** 行が指す場所。 */
  val placeIds: Set<PlaceId> get() = items.mapNotNullTo(LinkedHashSet()) { it.placeId }

  /** 中身が同じか（行の id は見ない）。保存や下書きが要るかの判定に使う。 */
  fun sameAs(other: PlanContent): Boolean = copy(items = items.map { it.copy(id = Uuid.NIL) }) == other.copy(items = other.items.map { it.copy(id = Uuid.NIL) })

  companion object {
    /** 新しい計画の中身（名前だけ・日付なし・日帰り・行なし）。 */
    fun empty(title: String): PlanContent = PlanContent(title, note = null, startDate = null, dayCount = 1, items = emptyList())
  }
}

/**
 * 計画の行（`plan_items` の 1 行）。計画の集約の中のエンティティ。[placeId] があれば場所の行、null なら予定の行（内容は [title]）。
 *
 * 画面の読み出しの `com.pathly.domain.query.PlanItemView`（場所の名前・座標入り）とは別物。場所は id でしか持たない。
 *
 * @property id 行の id（足したときに振る → adr/0077）。
 * @property plannedTime 着く時刻（0 時からの分）。
 * @property stayMinutes 滞在の目安（分）。
 */
data class PlanItem(
  val id: Uuid,
  val dayIndex: Int,
  val position: Int,
  val placeId: PlaceId?,
  val title: String?,
  val note: String?,
  val plannedTime: Int?,
  val stayMinutes: Int?,
) {
  val isPlace: Boolean get() = placeId != null

  /** 何日目の何番目か。 */
  val slot: PlanSlot get() = PlanSlot(id, dayIndex, position)

  /** [slot] の日・順番へ移した行。 */
  fun at(slot: PlanSlot): PlanItem = copy(dayIndex = slot.dayIndex, position = slot.position)
}
