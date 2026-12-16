package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.NamedPlaceRow
import com.pathly.data.local.entity.RegisteredPlaceRow
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RoomPlaceQueries] の、DAO の行を組み立て直すところ（距離で絞る・並べる・施設の判定）。 */
class RoomPlaceQueriesTest {

  private val wishlistFulfillmentDao = mockk<WishlistFulfillmentDao>(relaxed = true)
  private val placeDao = mockk<PlaceDao>(relaxed = true)
  private val googlePlaceDao = mockk<GooglePlaceDao>(relaxed = true)
  private val stopDao = mockk<StopDao>(relaxed = true)
  private val queries = RoomPlaceQueries(wishlistFulfillmentDao, placeDao, googlePlaceDao, stopDao)

  // 施設の紐付け・登録の名前と施設情報の書き込みは場所の集約へ、登録する場所を見つける・作るのは場所の確保へ移った
  // （→ PlaceEditUseCaseTest・PlaceAllocationTest）。

  @Test
  fun isFacilityNamed_onlyWhenAPlaceHoldsTheFacilityWithAName() = runTest {
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-none") } returns null
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-unnamed") } returns 1L
    coEvery { googlePlaceDao.getByPlace(1L) } returns GooglePlaceEntity(1L, "gp-unnamed", name = null)
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-named") } returns 2L
    coEvery { googlePlaceDao.getByPlace(2L) } returns GooglePlaceEntity(2L, "gp-named", name = "清瀧神社")

    assertFalse(queries.isFacilityNamed("gp-none"))
    assertFalse(queries.isFacilityNamed("gp-unnamed"))
    assertTrue(queries.isFacilityNamed("gp-named"))
  }

  @Test
  fun loadNearbyPlaces_nearestFirstWithinDetectionRadius() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(1L, "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    val near = queries.loadNearbyPlaces(35.0, 139.0)

    assertEquals(listOf(1L), near.map { it.placeId })
  }

  @Test
  fun loadNearbyPlaces_noneWithinRadius_returnsEmpty() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    assertTrue(queries.loadNearbyPlaces(35.0, 139.0).isEmpty())
  }

  @Test
  fun loadNearbyPlaces_returnsAllWithinRadiusNearestFirst() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(3L, "約30m先", 35.00027, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(1L, "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    assertEquals(listOf(1L, 3L), queries.loadNearbyPlaces(35.0, 139.0).map { it.placeId })
  }

  @Test
  fun loadPlacesAround_returnsWithinGivenRadiusNearestFirstWithDistance() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(3L, "約150m先", 35.00135, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(1L, "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(2L, "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    val around = queries.loadPlacesAround(35.0, 139.0, 200.0)

    // 半径の外（約1km）は出さず、近い順に距離を付けて返す。
    assertEquals(listOf(1L, 3L), around.map { it.place.placeId })
    assertEquals(0.0, around[0].distanceMeters, 0.01)
    assertTrue(around[1].distanceMeters in 140.0..160.0)
  }

  @Test
  fun loadNamedPlacesNear_carriesNameAndGoogleInfo() = runTest {
    coEvery { placeDao.getNamedPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      NamedPlaceRow(7L, "自宅", 35.0, 139.0, "gp-7", "Google の名前", "住所", 35.1, 139.1, "cafe", "カフェ・喫茶"),
    )

    val named = queries.loadNamedPlacesNear(35.0, 139.0).single()

    assertEquals("自宅", named.name)
    assertEquals("Google の名前", named.googleName)
    assertEquals("gp-7", named.googlePlaceId)
    assertEquals("cafe", named.category?.code)
    assertEquals(35.1, named.googleLatitude!!, 0.0)
  }
}
