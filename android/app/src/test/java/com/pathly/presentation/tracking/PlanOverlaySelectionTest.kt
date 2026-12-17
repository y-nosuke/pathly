package com.pathly.presentation.tracking

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

class PlanOverlaySelectionTest {

  private val today = LocalDate.of(2026, 11, 29)

  private fun plan(id: Uuid, start: LocalDate?, days: Int = 1, status: PlanStatus = PlanStatus.PLANNING) = PlanView(
    id = id,
    title = "計画${id.n}",
    note = null,
    startDate = start,
    dayCount = days,
    createdAt = Date(0),
    updatedAt = Date(0),
    status = status,
  )

  @Test
  fun `今日が日付に入る計画を開始日の早い順に自動で重ね、完了・中止は除く`() {
    val trip = plan(uuid(1), today.minusDays(1), days = 3)
    val dayTrip = plan(uuid(2), today)
    val other = plan(uuid(3), today.plusDays(1))
    val cancelled = plan(uuid(4), today, status = PlanStatus.CANCELLED)
    val done = plan(uuid(5), today, status = PlanStatus.DONE)

    assertEquals(listOf(uuid(1), uuid(2)), autoOverlayPlanIds(listOf(dayTrip, other, cancelled, trip, done), emptyList(), today))
  }

  @Test
  fun `記録中の経路が結び付いた計画も自動で重ねる（日付なしも）`() {
    val undated = plan(uuid(7), null, days = 2)
    val todays = plan(uuid(1), today)

    assertEquals(listOf(uuid(1), uuid(7)), autoOverlayPlanIds(listOf(todays), listOf(undated, todays), today))
  }

  @Test
  fun `自動の計画を外すとその日は戻らず、次の日はまた出る`() {
    val auto = listOf(uuid(1))
    val existing = setOf(uuid(1))
    val off = PlanOverlaySelection().toggle(uuid(1), on = false, autoIds = auto, today = today)

    assertEquals(emptyList<Uuid>(), off.shownIds(auto, existing, today))
    assertEquals(listOf(uuid(1)), off.shownIds(auto, existing, today.plusDays(1)))
  }

  @Test
  fun `外した自動の計画を重ね直しても手で重ねた計画にはしない`() {
    val auto = listOf(uuid(1))
    val back = PlanOverlaySelection()
      .toggle(uuid(1), on = false, autoIds = auto, today = today)
      .toggle(uuid(1), on = true, autoIds = auto, today = today)

    assertEquals(listOf(uuid(1)), back.shownIds(auto, setOf(uuid(1)), today))
    // 日付を変えて今日から外れたら消える。
    assertEquals(emptyList<Uuid>(), back.shownIds(emptyList(), setOf(uuid(1)), today))
  }

  @Test
  fun `手で重ねた計画は自動の後に並び、外すと消える`() {
    val auto = listOf(uuid(1))
    val existing = setOf(uuid(1), uuid(2), uuid(3))
    val on = PlanOverlaySelection()
      .toggle(uuid(3), on = true, autoIds = auto, today = today)
      .toggle(uuid(2), on = true, autoIds = auto, today = today)

    assertEquals(listOf(uuid(1), uuid(3), uuid(2)), on.shownIds(auto, existing, today))
    assertEquals(listOf(uuid(1), uuid(2)), on.toggle(uuid(3), on = false, autoIds = auto, today = today).shownIds(auto, existing, today))
  }

  @Test
  fun `消した計画は重ねない`() {
    val sel = PlanOverlaySelection().toggle(uuid(2), on = true, autoIds = emptyList(), today = today)

    assertEquals(emptyList<Uuid>(), sel.shownIds(listOf(uuid(1)), emptySet(), today))
    assertEquals(emptyList<Uuid>(), sel.prune(emptySet()).manualIds)
  }

  @Test
  fun `地図に出す日は今日が入れば今日の日、そうでなければ全部の日`() {
    assertEquals(2, overlayDayOf(plan(uuid(1), today.minusDays(1), days = 3), today))
    assertNull(overlayDayOf(plan(uuid(2), null, days = 2), today))
    assertNull(overlayDayOf(plan(uuid(3), today.plusDays(3), days = 2), today))
  }
}
