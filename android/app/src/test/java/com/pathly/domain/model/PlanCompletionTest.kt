package com.pathly.domain.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date

/** 記録を止めたときに「完了にしますか？」と聞くか（→ docs/specs/plans.md の「完了にするか聞く」）。 */
class PlanCompletionTest {

  private val today = LocalDate.of(2026, 11, 30)

  private fun traveling(start: LocalDate?, days: Int, manual: Boolean = false) = Plan(1L, "鎌倉", null, start, days, Date(0), Date(0), status = PlanStatus.TRAVELING, statusSetManually = manual)

  @Test
  fun asks_onTheLastDay_evenWithPlacesLeft() {
    assertTrue(PlanCompletion.shouldAsk(traveling(today.minusDays(1), 2), listOf(1L, 2L), setOf(1L), today))
    assertTrue("日帰りの当日", PlanCompletion.shouldAsk(traveling(today, 1), listOf(1L), emptySet(), today))
  }

  @Test
  fun doesNotAsk_inTheMiddleOfATrip_withPlacesLeft() {
    assertFalse(PlanCompletion.shouldAsk(traveling(today, 3), listOf(1L, 2L), setOf(1L), today))
  }

  @Test
  fun aPlanWithoutPlaces_countsAsAllVisited() {
    assertTrue("最後の日より前でも聞く", PlanCompletion.shouldAsk(traveling(today, 3), emptyList(), emptySet(), today))
  }

  @Test
  fun doesNotAsk_afterChoosingNotToBeAskedAgain() {
    assertFalse(PlanCompletion.shouldAsk(traveling(today, 1).copy(completionPromptOff = true), emptyList(), emptySet(), today))
  }

  @Test
  fun asks_whenEveryPlaceWasVisited_beforeTheLastDay() {
    assertTrue(PlanCompletion.shouldAsk(traveling(today, 3), listOf(1L, 2L, 1L), setOf(1L, 2L), today))
  }

  @Test
  fun asks_forUndatedPlans() {
    assertTrue(PlanCompletion.shouldAsk(traveling(null, 2), listOf(1L, 2L), emptySet(), today))
  }

  @Test
  fun doesNotAsk_unlessTheStatusIsTravelingByItself() {
    assertFalse("手で付けた状態", PlanCompletion.shouldAsk(traveling(today, 1, manual = true), emptyList(), emptySet(), today))
    assertFalse("もう自動で完了", PlanCompletion.shouldAsk(traveling(today, 1).copy(status = PlanStatus.DONE), emptyList(), emptySet(), today))
    assertFalse("準備中", PlanCompletion.shouldAsk(traveling(today, 1).copy(status = PlanStatus.PLANNING), emptyList(), emptySet(), today))
  }
}
