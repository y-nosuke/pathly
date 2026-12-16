package com.pathly.presentation.tracking

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.util.Date

class PlanOverlaySelectionTest {

  private val today = LocalDate.of(2026, 11, 29)

  private fun plan(id: Long, start: LocalDate?, days: Int = 1, status: PlanStatus = PlanStatus.PLANNING) = PlanView(
    id = id,
    title = "計画$id",
    note = null,
    startDate = start,
    dayCount = days,
    createdAt = Date(0),
    updatedAt = Date(0),
    status = status,
  )

  @Test
  fun `今日が日付に入る計画を開始日の早い順に自動で重ね、完了・中止は除く`() {
    val trip = plan(1, today.minusDays(1), days = 3)
    val dayTrip = plan(2, today)
    val other = plan(3, today.plusDays(1))
    val cancelled = plan(4, today, status = PlanStatus.CANCELLED)
    val done = plan(5, today, status = PlanStatus.DONE)

    assertEquals(listOf(1L, 2L), autoOverlayPlanIds(listOf(dayTrip, other, cancelled, trip, done), emptyList(), today))
  }

  @Test
  fun `記録中の経路が結び付いた計画も自動で重ねる（日付なしも）`() {
    val undated = plan(7, null, days = 2)
    val todays = plan(1, today)

    assertEquals(listOf(1L, 7L), autoOverlayPlanIds(listOf(todays), listOf(undated, todays), today))
  }

  @Test
  fun `自動の計画を外すとその日は戻らず、次の日はまた出る`() {
    val auto = listOf(1L)
    val existing = setOf(1L)
    val off = PlanOverlaySelection().toggle(1L, on = false, autoIds = auto, today = today)

    assertEquals(emptyList<Long>(), off.shownIds(auto, existing, today))
    assertEquals(listOf(1L), off.shownIds(auto, existing, today.plusDays(1)))
  }

  @Test
  fun `外した自動の計画を重ね直しても手で重ねた計画にはしない`() {
    val auto = listOf(1L)
    val back = PlanOverlaySelection()
      .toggle(1L, on = false, autoIds = auto, today = today)
      .toggle(1L, on = true, autoIds = auto, today = today)

    assertEquals(listOf(1L), back.shownIds(auto, setOf(1L), today))
    // 日付を変えて今日から外れたら消える。
    assertEquals(emptyList<Long>(), back.shownIds(emptyList(), setOf(1L), today))
  }

  @Test
  fun `手で重ねた計画は自動の後に並び、外すと消える`() {
    val auto = listOf(1L)
    val existing = setOf(1L, 2L, 3L)
    val on = PlanOverlaySelection()
      .toggle(3L, on = true, autoIds = auto, today = today)
      .toggle(2L, on = true, autoIds = auto, today = today)

    assertEquals(listOf(1L, 3L, 2L), on.shownIds(auto, existing, today))
    assertEquals(listOf(1L, 2L), on.toggle(3L, on = false, autoIds = auto, today = today).shownIds(auto, existing, today))
  }

  @Test
  fun `消した計画は重ねない`() {
    val sel = PlanOverlaySelection().toggle(2L, on = true, autoIds = emptyList(), today = today)

    assertEquals(emptyList<Long>(), sel.shownIds(listOf(1L), emptySet(), today))
    assertEquals(emptyList<Long>(), sel.prune(emptySet()).manualIds)
  }

  @Test
  fun `地図に出す日は今日が入れば今日の日、そうでなければ全部の日`() {
    assertEquals(2, overlayDayOf(plan(1, today.minusDays(1), days = 3), today))
    assertNull(overlayDayOf(plan(2, null, days = 2), today))
    assertNull(overlayDayOf(plan(3, today.plusDays(3), days = 2), today))
  }
}
