package com.pathly.domain.plan

import org.junit.Assert.assertEquals
import org.junit.Test

/** 計画の自動の状態（→ docs/specs/plans.md の「状態の移り方」）。 */
class PlanStatusTest {
  @Test
  fun auto_isPlanningWithoutTracks_andTravelingWithThem_neverDone() {
    assertEquals(PlanStatus.PLANNING, PlanStatus.auto(hasLinkedTracks = false))
    assertEquals("最後の日が過ぎても完了にはしない（聞く）", PlanStatus.TRAVELING, PlanStatus.auto(hasLinkedTracks = true))
  }
}
