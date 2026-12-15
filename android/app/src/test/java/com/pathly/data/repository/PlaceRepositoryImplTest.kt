package com.pathly.data.repository

import com.pathly.data.local.entity.RegisteredPlaceRow
import io.mockk.coEvery
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceRepositoryImplTest : PlaceStopRepositoryTestBase() {

  @Test
  fun findNearbyPlaces_nearestFirstWithinDetectionRadius() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(1L, "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    val near = places.findNearbyPlaces(35.0, 139.0)

    assertEquals(listOf(1L), near.map { it.placeId })
  }

  @Test
  fun findNearbyPlaces_noneWithinRadius_returnsEmpty() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    assertTrue(places.findNearbyPlaces(35.0, 139.0).isEmpty())
  }

  @Test
  fun findNearbyPlaces_returnsAllWithinRadiusNearestFirst() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(3L, "約30m先", 35.00027, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(1L, "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    assertEquals(listOf(1L, 3L), places.findNearbyPlaces(35.0, 139.0).map { it.placeId })
  }

  @Test
  fun findPlacesAround_returnsWithinGivenRadiusNearestFirstWithDistance() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(3L, "約150m先", 35.00135, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(1L, "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    val around = places.findPlacesAround(35.0, 139.0, 200.0)

    // 半径の外（約1km）は出さず、近い順に距離を付けて返す。
    assertEquals(listOf(1L, 3L), around.map { it.place.placeId })
    assertEquals(0.0, around[0].distanceMeters, 0.01)
    assertTrue(around[1].distanceMeters in 140.0..160.0)
  }
}
