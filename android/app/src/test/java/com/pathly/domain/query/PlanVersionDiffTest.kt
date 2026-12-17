package com.pathly.domain.query

import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/** 版と 1 つ前の版との違い（→ docs/specs/plans.md の「版を見る」）。 */
class PlanVersionDiffTest {

  private fun place(id: Uuid, day: Int, placeId: Uuid, time: Int? = null, stay: Int? = null, note: String? = null) = PlanItemView(id, uuid(1), day, 0, PlanPlace(placeId, "場所${placeId.n}", 35.0, 139.0), null, note, time, stay)

  private fun memo(id: Uuid, day: Int, title: String) = PlanItemView(id, uuid(1), day, 0, null, title, null, null, null)

  private fun detail(vararg items: PlanItemView, days: Int = 2, start: LocalDate? = null, title: String = "鎌倉") = PlanDetail(PlanView(uuid(1), title, null, start, days, Date(0), Date(0)), items.toList()).let { d ->
    // 並びは渡した順（日ごとの順番を振る）。
    d.copy(items = d.items.mapIndexed { i, it -> it.copy(position = i) })
  }

  @Test
  fun `場所の行は場所で、予定の行は内容で対応させ、足した・外した・移したを見分ける`() {
    val before = detail(place(uuid(1), 1, uuid(10)), place(uuid(2), 1, uuid(20)), memo(uuid(3), 2, "昼ごはん"))
    val after = detail(place(uuid(11), 1, uuid(10)), memo(uuid(12), 1, "昼ごはん"), place(uuid(13), 2, uuid(30)))

    val diff = PlanVersionDiff.of(before, after)

    assertEquals(PlanRowChange.KEPT, diff.rows.getValue(uuid(11)).change)
    assertEquals(PlanRowChange.MOVED, diff.rows.getValue(uuid(12)).change)
    assertEquals(2, diff.rows.getValue(uuid(12)).fromDay)
    assertEquals(PlanRowChange.ADDED, diff.rows.getValue(uuid(13)).change)
    assertEquals(listOf(uuid(20)), diff.removed.map { it.place?.placeId })
    assertEquals(1, diff.addedPlaces)
    assertEquals(1, diff.removedPlaces)
    assertEquals(0, diff.addedMemos)
    assertEquals(1, diff.movedCount)
  }

  @Test
  fun `変えた欄は前の値を持つ`() {
    val before = detail(place(uuid(1), 1, uuid(10), time = 600, stay = 60, note = "混む"))
    val after = detail(place(uuid(2), 1, uuid(10), time = 570, stay = 60, note = null))

    val row = PlanVersionDiff.of(before, after).rows.getValue(uuid(2))

    assertTrue(row.timeChanged)
    assertEquals(600, row.previousTime)
    assertFalse(row.stayChanged)
    assertTrue(row.noteChanged)
    assertEquals("混む", row.previousNote)
  }

  @Test
  fun `同じ場所が 2 つあれば並びの順に対応させる`() {
    val before = detail(place(uuid(1), 1, uuid(10), time = 600), place(uuid(2), 2, uuid(10), time = 900))
    val after = detail(place(uuid(3), 1, uuid(10), time = 600), place(uuid(4), 2, uuid(10), time = 900))

    val diff = PlanVersionDiff.of(before, after)

    assertTrue(diff.rows.values.all { it.change == PlanRowChange.KEPT && !it.timeChanged })
    assertTrue(diff.removed.isEmpty())
  }

  @Test
  fun `同じ日の中の並べ替えは並びの変更になる`() {
    val before = detail(place(uuid(1), 1, uuid(10)), place(uuid(2), 1, uuid(20)))
    val after = detail(place(uuid(3), 1, uuid(20)), place(uuid(4), 1, uuid(10)))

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
