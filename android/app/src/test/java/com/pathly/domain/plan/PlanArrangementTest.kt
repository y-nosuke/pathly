package com.pathly.domain.plan

import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanGroup
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

class PlanArrangementTest {

  @Test
  fun shrink_movesRowsOfRemovedDaysToTheEndOfTheNewLastDay_inDayThenPositionOrder() {
    val slots = listOf(
      PlanSlot(uuid(1), 1, 0),
      PlanSlot(uuid(2), 2, 0),
      PlanSlot(uuid(3), 2, 1),
      PlanSlot(uuid(4), 3, 1),
      PlanSlot(uuid(5), 3, 0),
      PlanSlot(uuid(6), 4, 0),
    )

    val moved = PlanArrangement.shrink(slots, 2)

    // 3 日目（順番 0 → 1）、4 日目の順に、2 日目の末尾（2 から）へ。
    assertEquals(
      listOf(PlanSlot(uuid(5), 2, 2), PlanSlot(uuid(4), 2, 3), PlanSlot(uuid(6), 2, 4)),
      moved,
    )
  }

  @Test
  fun shrink_toAnEmptyLastDay_startsFromZero() {
    val moved = PlanArrangement.shrink(listOf(PlanSlot(uuid(1), 1, 0), PlanSlot(uuid(2), 3, 0)), 2)

    assertEquals(listOf(PlanSlot(uuid(2), 2, 0)), moved)
  }

  @Test
  fun shrink_toDayTrip_putsEverythingOnDayOne() {
    val moved = PlanArrangement.shrink(listOf(PlanSlot(uuid(1), 2, 0), PlanSlot(uuid(2), 1, 5)), 1)

    assertEquals(listOf(PlanSlot(uuid(1), 1, 6)), moved)
  }

  @Test
  fun shrink_withoutRemovedRows_changesNothing() {
    assertTrue(PlanArrangement.shrink(listOf(PlanSlot(uuid(1), 1, 0), PlanSlot(uuid(2), 2, 0)), 2).isEmpty())
    assertTrue("増やすときも動かない", PlanArrangement.shrink(listOf(PlanSlot(uuid(1), 2, 0)), 5).isEmpty())
  }

  @Test
  fun movedByShrink_countsRowsOnRemovedDays() {
    val slots = listOf(PlanSlot(uuid(1), 1, 0), PlanSlot(uuid(2), 2, 0), PlanSlot(uuid(3), 3, 0))

    assertEquals(2, PlanArrangement.movedByShrink(slots, 1))
    assertEquals(0, PlanArrangement.movedByShrink(slots, 3))
  }

  @Test
  fun renumber_numbersEachDayFromZero_inTheGivenOrder() {
    val slots = PlanArrangement.renumber(listOf(uuid(10) to 1, uuid(11) to 2, uuid(12) to 1, uuid(13) to 2))

    assertEquals(
      listOf(PlanSlot(uuid(10), 1, 0), PlanSlot(uuid(11), 2, 0), PlanSlot(uuid(12), 1, 1), PlanSlot(uuid(13), 2, 1)),
      slots,
    )
  }

  @Test
  fun groupOn_splitsByStatusAndTheLastDay() {
    val today = LocalDate.of(2026, 11, 30)
    fun plan(start: LocalDate?, days: Int, status: PlanStatus = PlanStatus.PLANNING) = PlanView(uuid(1), "計画", null, start, days, Date(0), Date(0), status = status)

    assertEquals(PlanGroup.UNDATED, plan(null, 3).groupOn(today))
    assertEquals(PlanGroup.UPCOMING, plan(today, 1).groupOn(today))
    assertEquals("最後の日が今日なら、これから", PlanGroup.UPCOMING, plan(today.minusDays(1), 2).groupOn(today))
    assertEquals("準備中で最後の日が過ぎたら、日付が過ぎた", PlanGroup.OVERDUE, plan(today.minusDays(2), 2).groupOn(today))
    assertEquals(PlanGroup.TRAVELING, plan(today, 2, PlanStatus.TRAVELING).groupOn(today))
    assertEquals("日付なしでも旅行中は旅行中", PlanGroup.TRAVELING, plan(null, 1, PlanStatus.TRAVELING).groupOn(today))
    assertEquals("旅行中で最後の日が過ぎたら、日付が過ぎた", PlanGroup.OVERDUE, plan(today.minusDays(2), 2, PlanStatus.TRAVELING).groupOn(today))
    assertEquals("旅行中で最後の日が今日なら、旅行中", PlanGroup.TRAVELING, plan(today.minusDays(1), 2, PlanStatus.TRAVELING).groupOn(today))
    assertEquals("日付なしは経路から求めた最後の日で", PlanGroup.OVERDUE, plan(null, 2, PlanStatus.TRAVELING).groupOn(today, tripLastDay = today.minusDays(1)))
    assertEquals(PlanGroup.FINISHED, plan(today.minusDays(2), 2, PlanStatus.DONE).groupOn(today))
    assertEquals("日付が先でも中止は終わった", PlanGroup.FINISHED, plan(today.plusDays(3), 2, PlanStatus.CANCELLED).groupOn(today))
    assertNull(plan(null, 2).dateOf(1))
    assertEquals(LocalDate.of(2026, 12, 1), plan(today, 2).dateOf(2))
  }

  @Test
  fun placeNumbers_countOnlyPlaceRows_fromOneForEachDay() {
    fun item(id: Uuid, day: Int, place: Boolean) = PlanItemView(
      id = id,
      planId = uuid(1),
      dayIndex = day,
      position = id.n.toInt(),
      place = if (place) PlanPlace(id, "場所${id.n}", 35.0, 135.0) else null,
      title = if (place) null else "メモ",
      note = null,
      plannedTime = null,
      stayMinutes = null,
    )
    val detail = PlanDetail(
      PlanView(uuid(1), "計画", null, null, 2, Date(0), Date(0)),
      listOf(item(uuid(1), 1, true), item(uuid(2), 1, false), item(uuid(3), 1, true), item(uuid(4), 2, true)),
    )

    assertEquals(mapOf(uuid(1) to 1, uuid(3) to 2, uuid(4) to 1), detail.placeNumbers)
  }
}
