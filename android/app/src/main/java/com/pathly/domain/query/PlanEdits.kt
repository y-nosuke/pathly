package com.pathly.domain.query

import com.pathly.domain.plan.PlanArrangement
import com.pathly.domain.plan.PlanSlot
import com.pathly.domain.shared.newUuid
import java.time.LocalDate
import kotlin.uuid.Uuid

// 計画の編集（保存する前の下書きの上で行う → docs/specs/plans.md の「保存と下書き」）。
// どれも新しい PlanDetail を返す。行の並び（日・順番）はいつも振り直してそろえる。

/** 新しい計画（名前だけ・日付なし・日帰り・行なし）。 */
fun newPlanDetail(title: String, now: java.util.Date = java.util.Date()): PlanDetail = PlanDetail(PlanView(Uuid.NIL, title, null, null, 1, now, now), emptyList())

/** 名前を変える（メモはそのまま）。 */
fun PlanDetail.withTitle(title: String): PlanDetail = copy(plan = plan.copy(title = title))

/** 計画のメモを変える（空なら消す）。 */
fun PlanDetail.withNote(note: String?): PlanDetail = copy(plan = plan.copy(note = note?.ifBlank { null }))

/**
 * 開始日（null は日付なし）と日数を変える。日数を減らしたら、消える日の行は新しい最後の日の末尾へ移す（→ adr/0050）。
 */
fun PlanDetail.withDates(startDate: LocalDate?, dayCount: Int): PlanDetail {
  val days = dayCount.coerceAtLeast(1)
  val moved = PlanArrangement.shrink(items.map { PlanSlot(it.id, it.dayIndex, it.position) }, days).associateBy { it.itemId }
  val newItems = items.map { item -> moved[item.id]?.let { item.copy(dayIndex = it.dayIndex, position = it.position) } ?: item }
  return copy(plan = plan.copy(startDate = startDate, dayCount = days), items = newItems).normalized()
}

/** 場所の行を [day] 日目の末尾に足す。[newId] は足す行に振る id を返す（保存してもそのまま使う → adr/0077）。 */
fun PlanDetail.withPlacesAdded(day: Int, places: List<PlanPlace>, newId: () -> Uuid = ::newUuid): PlanDetail {
  val added = places.map { PlanItemView(newId(), plan.id, day, Int.MAX_VALUE, it, null, null, null, null) }
  return copy(items = items + added).normalized()
}

/** 予定の行を [day] 日目の末尾に足す。 */
fun PlanDetail.withMemoAdded(day: Int, title: String, plannedTime: Int?, note: String?, id: Uuid): PlanDetail = copy(items = items + PlanItemView(id, plan.id, day, Int.MAX_VALUE, null, title, note?.ifBlank { null }, plannedTime, null)).normalized()

/** 行の予定時刻・滞在の目安・メモ（予定の行は内容も）を変える。場所の行の名前は場所のもの。 */
fun PlanDetail.withItemUpdated(itemId: Uuid, title: String?, plannedTime: Int?, stayMinutes: Int?, note: String?): PlanDetail = copy(
  items = items.map { item ->
    if (item.id != itemId) {
      item
    } else {
      item.copy(
        title = if (item.isPlace) null else (title?.ifBlank { null } ?: item.title),
        plannedTime = plannedTime,
        stayMinutes = if (item.isPlace) stayMinutes else null,
        note = note?.ifBlank { null },
      )
    }
  },
)

/** 行を [day] 日目の末尾へ移す。 */
fun PlanDetail.withItemMovedToDay(itemId: Uuid, day: Int): PlanDetail {
  val item = items.firstOrNull { it.id == itemId } ?: return this
  if (item.dayIndex == day) return this
  return copy(items = items.map { if (it.id == itemId) it.copy(dayIndex = day, position = Int.MAX_VALUE) else it }).normalized()
}

/** 並べ替えた結果（上から順の行の id と、その行が入った日）にする。並びに無い行はそのまま後ろに残す。 */
fun PlanDetail.withOrder(order: List<Pair<Uuid, Int>>): PlanDetail {
  val slots = PlanArrangement.renumber(order).associateBy { it.itemId }
  return copy(items = items.map { item -> slots[item.id]?.let { item.copy(dayIndex = it.dayIndex, position = it.position) } ?: item }).normalized()
}

/** 行を外す（無ければそのまま）。 */
fun PlanDetail.withItemRemoved(itemId: Uuid): PlanDetail = if (items.none { it.id == itemId }) this else copy(items = items.filterNot { it.id == itemId }).normalized()

/**
 * [day] 日目を消す（日の見出しの ×）。その日の行は前の日の末尾へ移し（1 日目なら次の日の先頭）、後ろの日を 1 日ずつ詰める。
 * 日帰り（1 日だけ）は消せない。
 */
fun PlanDetail.withDayRemoved(day: Int): PlanDetail {
  if (plan.dayCount <= 1 || day !in 1..plan.dayCount) return this
  val ordered = normalized().items
  val target = if (day == 1) 1 else day - 1
  // 1 日目を消すときは、行を 2 日目（詰めると新しい 1 日目）の先頭へ。
  val result = mutableListOf<PlanItemView>()
  val removedDayItems = ordered.filter { it.dayIndex == day }
  for (d in 1..plan.dayCount) {
    if (d == day) continue
    val newDay = if (d > day) d - 1 else d
    val dayItems = ordered.filter { it.dayIndex == d }.map { it.copy(dayIndex = newDay) }
    if (day == 1 && d == 2) result += removedDayItems.map { it.copy(dayIndex = 1) }
    result += dayItems
    if (day != 1 && d == target) result += removedDayItems.map { it.copy(dayIndex = newDay) }
  }
  return copy(plan = plan.copy(dayCount = plan.dayCount - 1), items = result).renumberedInListOrder()
}

/** 日・順番で並べ直し、日ごとの順番を 0 から振り直す。 */
fun PlanDetail.normalized(): PlanDetail = copy(items = items.sortedWith(compareBy({ it.dayIndex }, { it.position }))).renumberedInListOrder()

/** 今のリストの並びのまま、日ごとの順番を 0 から振り直す（日ごとにまとまっていなければ日でまとめる）。 */
private fun PlanDetail.renumberedInListOrder(): PlanDetail {
  val stable = items.withIndex().sortedWith(compareBy({ it.value.dayIndex }, { it.index })).map { it.value }
  val counters = mutableMapOf<Int, Int>()
  return copy(
    items = stable.map { item ->
      val position = counters.getOrDefault(item.dayIndex, 0)
      counters[item.dayIndex] = position + 1
      item.copy(position = position)
    },
  )
}

/** 中身が同じか（名前・メモ・日付・日数・行の並びと中身。行の id と日時は見ない）。保存や下書きが要るかの判定に使う。 */
fun PlanDetail.sameContentAs(other: PlanDetail): Boolean = plan.title == other.plan.title &&
  plan.note == other.plan.note &&
  plan.startDate == other.plan.startDate &&
  plan.dayCount == other.plan.dayCount &&
  items.map { it.contentKey() } == other.items.map { it.contentKey() }

private fun PlanItemView.contentKey() = listOf(dayIndex, position, place?.placeId, title, note, plannedTime, stayMinutes)

/**
 * 保存済みの中身が、この画面の外で [before] から [after] に変わった分を、編集中の中身に当てる
 * （場所を消した・まとめた・その取り消し → docs/specs/plans.md の「計画で使っている場所」）。行は id で突き合わせる。
 *
 * - [after] で消えた行は外す。[after] に無くなった場所（付け替わったものを除く）を指すほかの行（保存していない行・下書きの行）も外す。
 * - [after] で場所が付け替わった行は、付け替わった先の場所にする。同じ場所を指すほかの行（保存していない行・下書きの行）も付け替える。
 * - [after] で戻った行（[before] に無かった行）は、まだ無ければ [after] と同じ日の末尾に足す（その日が無ければ最後の日）。
 *
 * 名前・日付・ほかの行の編集はそのまま残す。変わらなければ同じものを返す。
 */
fun PlanDetail.withSavedChanges(before: PlanDetail, after: PlanDetail): PlanDetail {
  val beforeById = before.items.associateBy { it.id }
  val afterById = after.items.associateBy { it.id }
  val removed = beforeById.keys - afterById.keys
  // 付け替わった場所（前の場所の id → 今の場所）。
  val repointed = buildMap {
    for (item in after.items) {
      val old = beforeById[item.id]?.place ?: continue
      val now = item.place ?: continue
      if (old.placeId != now.placeId) put(old.placeId, now)
    }
  }
  // 計画から無くなった場所（消した）。保存していない行も、もう指せない。
  val vanished = before.placeIds() - after.placeIds() - repointed.keys
  val restored = after.items.filter { it.id !in beforeById }
  if (removed.isEmpty() && repointed.isEmpty() && vanished.isEmpty() && restored.isEmpty()) return this
  val kept = items.filter { it.id !in removed && it.place?.placeId !in vanished }.map { item ->
    val now = item.place?.let { repointed[it.placeId] }
    if (now != null) item.copy(place = now) else item
  }
  val keptIds = kept.mapTo(HashSet()) { it.id }
  val added = restored.filter { it.id !in keptIds }.map {
    it.copy(planId = plan.id, dayIndex = it.dayIndex.coerceAtMost(plan.dayCount), position = Int.MAX_VALUE)
  }
  val next = copy(items = kept + added).normalized()
  return if (next == this) this else next
}

private fun PlanDetail.placeIds(): Set<Uuid> = items.mapNotNullTo(HashSet()) { it.place?.placeId }

/**
 * 消えた場所 [placeIds] を指す行を外す。ただし [saved]（保存済みの中身）がまだ指している場所の行は残す。その場所は
 * まとめた先へ付け替わるかもしれず、保存済みの中身の変化（[withSavedChanges]）が後から付け替える・外す。
 */
fun PlanDetail.withItemsOfPlacesRemoved(placeIds: Set<Uuid>, saved: PlanDetail?): PlanDetail {
  val gone = placeIds - saved?.placeIds().orEmpty()
  if (gone.isEmpty()) return this
  val kept = items.filter { it.place?.placeId !in gone }
  return if (kept.size == items.size) this else copy(items = kept).normalized()
}
