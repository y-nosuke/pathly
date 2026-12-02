package com.pathly.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** 計画の状態の決まり（→ docs/specs/plans.md の「状態の移り方」）。 */
class PlanStatusRulesTest {

  private val zone = ZoneId.of("Asia/Tokyo")
  private val today = LocalDate.of(2026, 11, 30)

  private fun plan(start: LocalDate?, days: Int = 1, status: PlanStatus = PlanStatus.PLANNING) = Plan(1, "計画", null, start, days, Date(0), Date(0), status = status)

  private fun track(day: LocalDate, active: Boolean = false) = TrackStart(day.toEpochDay(), Date.from(day.atTime(10, 0).atZone(zone).toInstant()), active)

  @Test
  fun autoStatus_isPlanningWithoutTracks_andTravelingWithThem_neverDone() {
    assertEquals(PlanStatus.PLANNING, PlanStatusRules.autoStatus(hasLinkedTracks = false))
    assertEquals("最後の日が過ぎても完了にはしない（聞く）", PlanStatus.TRAVELING, PlanStatusRules.autoStatus(hasLinkedTracks = true))
  }

  @Test
  fun lastDay_ofAnUndatedPlan_isTheLastDayALinkedTrackStarted() {
    val undated = plan(null, days = 3)
    val linked = listOf(track(today.minusDays(4)), track(today.minusDays(2)))
    assertEquals(today.minusDays(2), PlanStatusRules.lastDay(undated, linked, zone))
    assertNull(PlanStatusRules.lastDay(undated, emptyList(), zone))
    assertEquals("日付ありなら計画の最後の日", today.plusDays(2), PlanStatusRules.lastDay(plan(today, days = 3), linked, zone))
  }

  @Test
  fun tripLastDay_ofAnUndatedPlan_countsFromTheFirstLinkedTrack() {
    val linked = listOf(track(today.minusDays(1)), track(today))
    assertEquals("3 日の計画は、最初の経路の日から数えて 3 日目", today.plusDays(1), PlanStatusRules.tripLastDay(plan(null, days = 3), linked, zone))
    assertEquals("日帰りは最初の経路の日", today.minusDays(1), PlanStatusRules.tripLastDay(plan(null), linked, zone))
    assertNull(PlanStatusRules.tripLastDay(plan(null, days = 3), emptyList(), zone))
    assertEquals("日付ありなら計画の最後の日", today.plusDays(2), PlanStatusRules.tripLastDay(plan(today, days = 3), linked, zone))
  }

  @Test
  fun overdue_isOnlyPlanningWithAPastLastDay() {
    assertTrue(PlanStatusRules.isOverdue(plan(today.minusDays(1)), today))
    assertFalse("最後の日が今日なら過ぎていない", PlanStatusRules.isOverdue(plan(today), today))
    assertFalse(PlanStatusRules.isOverdue(plan(null), today))
    assertFalse(PlanStatusRules.isOverdue(plan(today.minusDays(1), status = PlanStatus.CANCELLED), today))
  }

  @Test
  fun manualActions_finishFromPlanningOrTraveling_andUndoAnyDoneOrCancelled() {
    assertTrue(PlanStatusRules.canFinishManually(plan(today)))
    assertTrue(PlanStatusRules.canFinishManually(plan(today, status = PlanStatus.TRAVELING)))
    assertFalse(PlanStatusRules.canFinishManually(plan(today, status = PlanStatus.DONE)))
    assertTrue(PlanStatusRules.canUndoManually(plan(today, status = PlanStatus.DONE)))
    assertTrue(PlanStatusRules.canUndoManually(plan(today, status = PlanStatus.CANCELLED)))
    assertFalse(PlanStatusRules.canUndoManually(plan(today, status = PlanStatus.TRAVELING)))
  }

  @Test
  fun unknownStatusName_isPlanning() {
    assertEquals(PlanStatus.PLANNING, PlanStatus.of("SOMETHING"))
    assertEquals(PlanStatus.CANCELLED, PlanStatus.of("CANCELLED"))
  }
}
