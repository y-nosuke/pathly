package com.pathly.domain.plan

import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.newUuid
import java.time.LocalDate
import kotlin.uuid.Uuid

// 計画の中身の編集（保存する前の下書きの上で行う → docs/specs/plans.md の「保存と下書き」・adr/0094）。
// どれも新しい PlanContent を返す。行を動かしたら、いつも決まりを当て直す（PlanContent.arranged）。

/** 名前を変える（メモはそのまま）。 */
fun PlanContent.withTitle(title: String): PlanContent = copy(title = title)

/** 計画のメモを変える（空なら消す）。 */
fun PlanContent.withNote(note: String?): PlanContent = copy(note = note?.ifBlank { null })

/**
 * 開始日（null は日付なし）と日数を変える。日数を減らしたら、消える日の行は新しい最後の日の末尾へ移す（→ adr/0050）。
 */
fun PlanContent.withDates(startDate: LocalDate?, dayCount: Int): PlanContent = copy(startDate = startDate, dayCount = dayCount).arranged()

/** 場所の行を [day] 日目の末尾に足す。[newId] は足す行に振る id を返す（保存してもそのまま使う → adr/0077）。 */
fun PlanContent.withPlacesAdded(day: Int, placeIds: List<PlaceId>, newId: () -> Uuid = ::newUuid): PlanContent = withItemsAdded(placeIds.map { PlanItem(newId(), day, 0, it, null, null, null, null) })

/** 予定の行を [day] 日目の末尾に足す。 */
fun PlanContent.withMemoAdded(day: Int, title: String, plannedTime: Int?, note: String?, id: Uuid): PlanContent = withItemsAdded(listOf(PlanItem(id, day, 0, null, title, note?.ifBlank { null }, plannedTime, null)))

/** [added] の行を、それぞれの日の末尾に、渡した順で足す（順番の値は見ない）。 */
private fun PlanContent.withItemsAdded(added: List<PlanItem>): PlanContent = copy(items = items + added.map { it.copy(position = endOf(it.dayIndex)) }).arranged()

private fun PlanContent.endOf(day: Int): Int = PlanArrangement.endOf(items.map { it.slot }, day)

/** 行の予定時刻・滞在の目安・メモ（予定の行は内容も）を変える。場所の行の名前は場所のもの。 */
fun PlanContent.withItemUpdated(itemId: Uuid, title: String?, plannedTime: Int?, stayMinutes: Int?, note: String?): PlanContent = copy(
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
fun PlanContent.withItemMovedToDay(itemId: Uuid, day: Int): PlanContent {
  val item = items.firstOrNull { it.id == itemId } ?: return this
  if (item.dayIndex == day) return this
  val end = endOf(day)
  return copy(items = items.map { if (it.id == itemId) it.copy(dayIndex = day, position = end) else it }).arranged()
}

/** 並べ替えた結果（上から順の行の id と、その行が入った日）にする。並びに無い行はそのまま後ろに残す。 */
fun PlanContent.withOrder(order: List<Pair<Uuid, Int>>): PlanContent {
  val slots = PlanArrangement.renumber(order).associateBy { it.itemId }
  return copy(items = items.map { item -> slots[item.id]?.let(item::at) ?: item }).arranged()
}

/** 行を外す（無ければそのまま）。 */
fun PlanContent.withItemRemoved(itemId: Uuid): PlanContent = if (items.none { it.id == itemId }) this else copy(items = items.filterNot { it.id == itemId }).arranged()

/**
 * [day] 日目を消す（日の見出しの ×）。その日の行は前の日の末尾へ移し（1 日目なら次の日の先頭）、後ろの日を 1 日ずつ詰める。
 * 日帰り（1 日だけ）は消せない。
 */
fun PlanContent.withDayRemoved(day: Int): PlanContent {
  if (dayCount <= 1 || day !in 1..dayCount) return this
  // 消す日と後ろの日を 1 つ前へずらすだけでよい。上からの順は変えないので、消す日の行は、前の日の行の後ろ（1 日目なら次の日の行の前）に入る。
  val shifted = arranged().items.mapIndexed { index, item ->
    item.copy(dayIndex = if (item.dayIndex < day) item.dayIndex else (item.dayIndex - 1).coerceAtLeast(1), position = index)
  }
  return copy(dayCount = dayCount - 1, items = shifted).arranged()
}

/**
 * 保存済みの中身が、この編集の外で [before] から [after] に変わった分を、編集中の中身に当てる
 * （場所を消した・まとめた・その取り消し → docs/specs/plans.md の「計画で使っている場所」）。行は id で突き合わせる。
 *
 * - [after] で消えた行は外す。[after] に無くなった場所（付け替わったものを除く）を指すほかの行（保存していない行・下書きの行）も外す。
 * - [after] で場所が付け替わった行は、付け替わった先の場所にする。同じ場所を指すほかの行（保存していない行・下書きの行）も付け替える。
 * - [after] で戻った行（[before] に無かった行）は、まだ無ければ [after] と同じ日の末尾に足す（その日が無ければ最後の日）。
 *
 * 名前・日付・ほかの行の編集はそのまま残す。変わらなければ同じものを返す。
 */
fun PlanContent.withSavedChanges(before: PlanContent, after: PlanContent): PlanContent {
  val beforeById = before.items.associateBy { it.id }
  val afterById = after.items.associateBy { it.id }
  val removed = beforeById.keys - afterById.keys
  // 付け替わった場所（前の場所の id → 今の場所の id）。
  val repointed = buildMap {
    for (item in after.items) {
      val old = beforeById[item.id]?.placeId ?: continue
      val now = item.placeId ?: continue
      if (old != now) put(old, now)
    }
  }
  // 計画から無くなった場所（消した）。保存していない行も、もう指せない。
  val vanished = before.placeIds - after.placeIds - repointed.keys
  val restored = after.items.filter { it.id !in beforeById }
  if (removed.isEmpty() && repointed.isEmpty() && vanished.isEmpty() && restored.isEmpty()) return this
  val kept = items.filter { it.id !in removed && it.placeId !in vanished }.map { item ->
    repointed[item.placeId]?.let { item.copy(placeId = it) } ?: item
  }
  val keptIds = kept.mapTo(HashSet()) { it.id }
  val added = restored.filter { it.id !in keptIds }.map { it.copy(dayIndex = it.dayIndex.coerceAtMost(dayCount)) }
  val next = copy(items = kept).withItemsAdded(added)
  return if (next == this) this else next
}

/**
 * 消えた場所 [placeIds] を指す行を外す。ただし [saved]（保存済みの中身）がまだ指している場所の行は残す。その場所は
 * まとめた先へ付け替わるかもしれず、保存済みの中身の変化（[withSavedChanges]）が後から付け替える・外す。
 */
fun PlanContent.withItemsOfPlacesRemoved(placeIds: Set<PlaceId>, saved: PlanContent?): PlanContent {
  val gone = placeIds - saved?.placeIds.orEmpty()
  val kept = items.filter { it.placeId !in gone }
  return if (kept.size == items.size) this else copy(items = kept).arranged()
}
