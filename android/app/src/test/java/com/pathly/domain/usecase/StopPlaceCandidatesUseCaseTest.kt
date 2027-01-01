package com.pathly.domain.usecase

import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FakePlaceAllocationQueries
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.FakePlaceSearch
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlace
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * 立ち寄りの場所を選ぶシートに並べる登録済みの場所（→ docs/specs/stops.md の「場所を選ぶシート」）。
 * 距離はいつも立ち寄りの地点から測る。
 */
class StopPlaceCandidatesUseCaseTest {

  private val places = FakePlaceRepository()
  private val placeQueries = mockk<PlaceQueries>()
  private val search = FakePlaceSearch()
  private val useCase = StopPlaceCandidatesUseCase(FakePlaceAllocationQueries(places), placeQueries, testFacilityResolver(places, search))
  private val here = Coordinate(35.0, 139.0)

  @Test
  fun nearby_listsPlacesWithin30m_inTheOrderTheyWouldBeJoined() = runTest {
    // 同じ距離の 2 件は作った順。近い方があればそれが先頭。
    places.put(testPlace(uuid(6), name = "少し離れた", anchor = Coordinate(35.0001, 139.0), at = Instant.parse("2025-01-01T00:00:00Z")))
    places.put(testPlace(uuid(8), name = "新しい方", at = Instant.parse("2026-02-01T00:00:00Z")))
    places.put(testPlace(uuid(7), name = "古い方", at = Instant.parse("2026-01-01T00:00:00Z")))
    places.put(testPlace(uuid(9), name = "遠い", anchor = Coordinate(35.001, 139.0)))

    val nearby = useCase.nearby(here)

    assertEquals("近い順（同じ距離なら先に作った順）", listOf(uuid(7), uuid(8), uuid(6)), nearby.map { it.placeId })
    assertEquals("古い方", nearby.first().name)
  }

  @Test
  fun inArea_takesThePlacesNearestTheMapCenter_andListsThemByDistanceFromTheStop() = runTest {
    // 地図の中心は立ち寄りから北へ約 1km。中心に近い 20 件だけを出し、並びと距離は立ち寄りから。
    val center = Coordinate(35.009, 139.0)
    (0 until StopPlaceCandidatesUseCase.AREA_LIMIT + 1).forEach { i ->
      places.put(testPlace(uuid(100 + i), anchor = Coordinate(35.009 + i * 0.00005, 139.0)))
    }
    val area = GeoBounds(south = 35.008, west = 138.99, north = 35.011, east = 139.01)

    val listed = useCase.inArea(area, center, origin = here)

    assertEquals(StopPlaceCandidatesUseCase.AREA_LIMIT, listed.size)
    // 中心からいちばん遠い（北の端の）1 件が外れる。
    assertEquals((0 until StopPlaceCandidatesUseCase.AREA_LIMIT).map { uuid(100 + it) }, listed.map { it.placeId })
    assertEquals(listed.sortedBy { it.distanceMeters }, listed)
    assertEquals(1000.0, listed.first().distanceMeters, 5.0)
  }

  @Test
  fun holding_findsThePlaceThatHasTheFacility() = runTest {
    places.put(testPlace(uuid(7), facility = FacilityLink("g-luup", "LUUP")))

    assertEquals(uuid(7), useCase.holding(PickedFacility.Confirmed("g-luup", null), here)?.placeId)
    assertEquals("g-luup", useCase.holding(PickedFacility.Confirmed("g-luup", null), here)?.googlePlaceId)
    assertNull(useCase.holding(PickedFacility.Confirmed("g-other", null), here))
  }

  @Test
  fun holding_facilityTappedOnTheMap_isLookedUpOnce_thenRemembered() = runTest {
    places.put(testPlace(uuid(7), facility = FacilityLink("g-luup", "LUUP")))
    search.details["poi-luup"] = PlaceSearchResult("g-luup", "LUUP", null, null, 35.0, 139.0)
    val icon = PickedFacility.OnMap("poi-luup", "LUUP")

    assertEquals(uuid(7), useCase.holding(icon, here)?.placeId)
    assertEquals(uuid(7), useCase.holding(icon, here)?.placeId)

    assertEquals("2 回目は覚えた ID で分かるので、問い合わせない", listOf("poi-luup"), search.fetched)
  }

  @Test
  fun holding_facilityTappedOnTheMap_offline_isNotFound() = runTest {
    places.put(testPlace(uuid(7), facility = FacilityLink("g-luup", "LUUP")))

    assertNull(useCase.holding(PickedFacility.OnMap("poi-luup", "LUUP"), here))
    assertEquals("何も覚えない", emptyList<Any>(), places[uuid(7)]?.mapPois)
  }

  @Test
  fun hiddenNear_ignoresPlacesShownOnTheMap() = runTest {
    val shown = RegisteredPlace(placeId = uuid(1), name = "見えている", latitude = 35.0, longitude = 139.0)
    val hidden = RegisteredPlace(placeId = uuid(2), name = "隠れている", latitude = 35.0001, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(shown, hidden)

    assertEquals(hidden, useCase.hiddenNear(here) { it.placeId == uuid(1) })
    assertNull(useCase.hiddenNear(here) { true })
  }
}
