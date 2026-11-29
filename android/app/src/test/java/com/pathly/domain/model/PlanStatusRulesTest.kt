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

  private fun plan(start: LocalDate?, days: Int = 1, status: PlanStatus = PlanStatus.PLANNING, manual: Boolean = false) = Plan(1, "計画", null, start, days, Date(0), Date(0), status = status, statusSetManually = manual)

  private fun track(day: LocalDate, active: Boolean = false) = TrackStart(day.toEpochDay(), Date.from(day.atTime(10, 0).atZone(zone).toInstant()), active)

  @Test
  fun noLinkedTrack_isPlanning_evenAfterTheLastDay() {
    assertEquals(PlanStatus.PLANNING, PlanStatusRules.autoStatus(plan(today.minusDays(5)), emptyList(), today, zone))
    assertEquals(PlanStatus.PLANNING, PlanStatusRules.autoStatus(plan(null), emptyList(), today, zone))
  }

  @Test
  fun linkedTrack_isTraveling_untilTheLastDayPasses() {
    val trip = plan(today.minusDays(1), days = 2)
    assertEquals(PlanStatus.TRAVELING, PlanStatusRules.autoStatus(trip, listOf(track(today.minusDays(1))), today, zone))
    assertEquals("最後の日の翌日には完了", PlanStatus.DONE, PlanStatusRules.autoStatus(trip, listOf(track(today.minusDays(1))), today.plusDays(1), zone))
  }

  @Test
  fun recordingTrack_keepsItTraveling_afterTheLastDay() {
    val trip = plan(today.minusDays(3))
    assertEquals(PlanStatus.TRAVELING, PlanStatusRules.autoStatus(trip, listOf(track(today.minusDays(3), active = true)), today, zone))
  }

  @Test
  fun undatedPlan_usesTheLastDayALinkedTrackStarted() {
    val undated = plan(null, days = 3)
    val linked = listOf(track(today.minusDays(4)), track(today.minusDays(2)))
    assertEquals(today.minusDays(2), PlanStatusRules.lastDay(undated, linked, zone))
    assertEquals(PlanStatus.DONE, PlanStatusRules.autoStatus(undated, linked, today, zone))
    assertEquals(PlanStatus.TRAVELING, PlanStatusRules.autoStatus(undated, linked + track(today), today, zone))
    assertNull(PlanStatusRules.lastDay(undated, emptyList(), zone))
    assertEquals("日付ありなら計画の最後の日", today.plusDays(2), PlanStatusRules.lastDay(plan(today, days = 3), linked, zone))
  }

  @Test
  fun dayPassedAt_isTheNextMidnight() {
    assertEquals(Date.from(today.plusDays(1).atStartOfDay(zone).toInstant()), PlanStatusRules.dayPassedAt(today, zone))
  }

  @Test
  fun overdue_isOnlyPlanningWithAPastLastDay() {
    assertTrue(PlanStatusRules.isOverdue(plan(today.minusDays(1)), today))
    assertFalse("最後の日が今日なら過ぎていない", PlanStatusRules.isOverdue(plan(today), today))
    assertFalse(PlanStatusRules.isOverdue(plan(null), today))
    assertFalse(PlanStatusRules.isOverdue(plan(today.minusDays(1), status = PlanStatus.CANCELLED, manual = true), today))
  }

  @Test
  fun manualActions_finishFromPlanningOrTraveling_andUndoOnlyWhatWasSetByHand() {
    assertTrue(PlanStatusRules.canFinishManually(plan(today)))
    assertTrue(PlanStatusRules.canFinishManually(plan(today, status = PlanStatus.TRAVELING)))
    assertFalse(PlanStatusRules.canFinishManually(plan(today, status = PlanStatus.DONE)))
    assertTrue(PlanStatusRules.canUndoManually(plan(today, status = PlanStatus.DONE, manual = true)))
    assertTrue(PlanStatusRules.canUndoManually(plan(today, status = PlanStatus.CANCELLED, manual = true)))
    assertFalse("自動の完了は取り消せない", PlanStatusRules.canUndoManually(plan(today, status = PlanStatus.DONE)))
  }

  @Test
  fun unknownStatusName_isPlanning() {
    assertEquals(PlanStatus.PLANNING, PlanStatus.of("SOMETHING"))
    assertEquals(PlanStatus.CANCELLED, PlanStatus.of("CANCELLED"))
  }
}
