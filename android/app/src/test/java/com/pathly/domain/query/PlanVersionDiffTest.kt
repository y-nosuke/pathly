package com.pathly.domain.query

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date

/** 版と 1 つ前の版との違い（→ docs/specs/plans.md の「版を見る」）。 */
class PlanVersionDiffTest {

  private fun place(id: Long, day: Int, placeId: Long, time: Int? = null, stay: Int? = null, note: String? = null) = PlanItemView(id, 1L, day, 0, PlanPlace(placeId, "場所$placeId", 35.0, 139.0), null, note, time, stay)

  private fun memo(id: Long, day: Int, title: String) = PlanItemView(id, 1L, day, 0, null, title, null, null, null)

  private fun detail(vararg items: PlanItemView, days: Int = 2, start: LocalDate? = null, title: String = "鎌倉") = PlanDetail(PlanView(1L, title, null, start, days, Date(0), Date(0)), items.toList()).let { d ->
    // 並びは渡した順（日ごとの順番を振る）。
    d.copy(items = d.items.mapIndexed { i, it -> it.copy(position = i) })
  }

  @Test
  fun `場所の行は場所で、予定の行は内容で対応させ、足した・外した・移したを見分ける`() {
    val before = detail(place(1, 1, 10), place(2, 1, 20), memo(3, 2, "昼ごはん"))
    val after = detail(place(11, 1, 10), memo(12, 1, "昼ごはん"), place(13, 2, 30))

    val diff = PlanVersionDiff.of(before, after)

    assertEquals(PlanRowChange.KEPT, diff.rows.getValue(11).change)
    assertEquals(PlanRowChange.MOVED, diff.rows.getValue(12).change)
    assertEquals(2, diff.rows.getValue(12).fromDay)
    assertEquals(PlanRowChange.ADDED, diff.rows.getValue(13).change)
    assertEquals(listOf(20L), diff.removed.map { it.place?.placeId })
    assertEquals(1, diff.addedPlaces)
    assertEquals(1, diff.removedPlaces)
    assertEquals(0, diff.addedMemos)
    assertEquals(1, diff.movedCount)
  }

  @Test
  fun `変えた欄は前の値を持つ`() {
    val before = detail(place(1, 1, 10, time = 600, stay = 60, note = "混む"))
    val after = detail(place(2, 1, 10, time = 570, stay = 60, note = null))

    val row = PlanVersionDiff.of(before, after).rows.getValue(2)

    assertTrue(row.timeChanged)
    assertEquals(600, row.previousTime)
    assertFalse(row.stayChanged)
    assertTrue(row.noteChanged)
    assertEquals("混む", row.previousNote)
  }

  @Test
  fun `同じ場所が 2 つあれば並びの順に対応させる`() {
    val before = detail(place(1, 1, 10, time = 600), place(2, 2, 10, time = 900))
    val after = detail(place(3, 1, 10, time = 600), place(4, 2, 10, time = 900))

    val diff = PlanVersionDiff.of(before, after)

    assertTrue(diff.rows.values.all { it.change == PlanRowChange.KEPT && !it.timeChanged })
    assertTrue(diff.removed.isEmpty())
  }

  @Test
  fun `同じ日の中の並べ替えは並びの変更になる`() {
    val before = detail(place(1, 1, 10), place(2, 1, 20))
    val after = detail(place(3, 1, 20), place(4, 1, 10))

    val diff = PlanVersionDiff.of(before, after)

    assertTrue(diff.reordered)
    assertEquals(0, diff.movedCount)
  }

  @Test
  fun `名前・日付・日数の変更`() {
    val before = detail(days = 2, start = null, title = "鎌倉")
    val after = detail(days = 3, start = LocalDate.of(2026, 12, 1), title = "鎌倉と江ノ島")

    val diff = PlanVersionDiff.of(before, after)

    assertTrue(diff.titleChanged)
    assertTrue(diff.startDateChanged)
    assertEquals(null, diff.previousStartDate)
    assertTrue(diff.dayCountChanged)
    assertEquals(2, diff.previousDayCount)
    assertFalse(diff.reordered)
  }
}
