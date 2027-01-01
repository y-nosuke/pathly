package com.pathly.domain.place

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 自動の名前付けで施設を 1 つに決めるか（→ docs/specs/stops.md の「名前が付く条件」）。 */
class NearbyFacilityChoiceTest {

  private data class Candidate(val name: String, val distance: Double?, val category: String? = null)

  private fun choose(vararg candidates: Candidate) = NearbyFacilityChoice.choose(candidates.toList(), { it.category }, { it.distance })?.name

  @Test
  fun noCandidate_decidesNothing() = assertNull(choose())

  @Test
  fun onlyOne_isChosen() = assertEquals("店", choose(Candidate("店", 40.0)))

  @Test
  fun clearlyNearest_isChosen_whateverTheOrder() = assertEquals("近い", choose(Candidate("遠い", 30.0), Candidate("近い", 15.0)))

  @Test
  fun closeRivals_decideNothing() = assertNull(choose(Candidate("A", 10.0), Candidate("B", 24.9), Candidate("C", 45.0)))

  @Test
  fun parkingAndAtm_areNotCandidates() {
    assertEquals("店", choose(Candidate("駐車場", 2.0, "parking"), Candidate("ATM", 3.0, "atm"), Candidate("店", 20.0, "store")))
    assertNull(choose(Candidate("駐車場", 2.0, "parking_lot")))
  }

  @Test
  fun unknownDistance_amongSeveral_decidesNothing() {
    assertNull(choose(Candidate("A", 10.0), Candidate("B", null)))
    assertEquals("A", choose(Candidate("A", null)))
  }
}
