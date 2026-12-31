package com.pathly.domain.query

import com.pathly.domain.place.PickedFacility
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 作る前に聞く相手（→ docs/specs/places.md の「同じ場所を二重に作らない」）。 */
class HiddenNearbyPlaceTest {

  private val queries = mockk<PlaceQueries>()
  private val nearest = mockk<RegisteredPlace> { every { placeId } returns uuid(1) }
  private val farther = mockk<RegisteredPlace> { every { placeId } returns uuid(2) }

  @Test
  fun nearestPlaceNotShownOnMap_isAskedAbout() = runTest {
    coEvery { queries.loadNearbyPlaces(35.0, 139.0) } returns listOf(nearest, farther)

    assertEquals(nearest, queries.loadHiddenNearby(35.0, 139.0, facility = null) { false })
    assertEquals(farther, queries.loadHiddenNearby(35.0, 139.0, facility = null) { it.placeId == uuid(1) })
    assertNull(queries.loadHiddenNearby(35.0, 139.0, facility = null) { true })
  }

  @Test
  fun pickedFacility_isNotAskedAbout() = runTest {
    assertNull(queries.loadHiddenNearby(35.0, 139.0, mockk<PickedFacility.Confirmed>()) { false })

    coVerify(exactly = 0) { queries.loadNearbyPlaces(any(), any()) }
  }
}
