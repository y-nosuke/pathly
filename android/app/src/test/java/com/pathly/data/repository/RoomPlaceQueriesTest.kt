package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.NamedPlaceRow
import com.pathly.data.local.entity.RegisteredPlaceRow
import com.pathly.testing.uuid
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
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-unnamed") } returns uuid(1)
    coEvery { googlePlaceDao.getByPlace(uuid(1)) } returns GooglePlaceEntity(uuid(1), "gp-unnamed", name = null)
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-named") } returns uuid(2)
    coEvery { googlePlaceDao.getByPlace(uuid(2)) } returns GooglePlaceEntity(uuid(2), "gp-named", name = "清瀧神社")

    assertFalse(queries.isFacilityNamed("gp-none"))
    assertFalse(queries.isFacilityNamed("gp-unnamed"))
    assertTrue(queries.isFacilityNamed("gp-named"))
  }

  @Test
  fun loadNearbyPlaces_nearestFirstWithinDetectionRadius() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(uuid(1), "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(uuid(2), "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    val near = queries.loadNearbyPlaces(35.0, 139.0)

    assertEquals(listOf(uuid(1)), near.map { it.placeId })
  }

  @Test
  fun loadNearbyPlaces_noneWithinRadius_returnsEmpty() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(uuid(2), "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    assertTrue(queries.loadNearbyPlaces(35.0, 139.0).isEmpty())
  }

  @Test
  fun loadNearbyPlaces_returnsAllWithinRadiusNearestFirst() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(uuid(3), "約30m先", 35.00027, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(uuid(1), "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(uuid(2), "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    assertEquals(listOf(uuid(1), uuid(3)), queries.loadNearbyPlaces(35.0, 139.0).map { it.placeId })
  }

  @Test
  fun loadPlacesAround_returnsWithinGivenRadiusNearestFirstWithDistance() = runTest {
    coEvery { placeDao.getRegisteredPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      RegisteredPlaceRow(uuid(3), "約150m先", 35.00135, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(uuid(1), "同じ地点", 35.0, 139.0, 0, 0, null, null, false),
      RegisteredPlaceRow(uuid(2), "約1km先", 35.01, 139.0, 0, 0, null, null, false),
    )

    val around = queries.loadPlacesAround(35.0, 139.0, 200.0)

    // 半径の外（約1km）は出さず、近い順に距離を付けて返す。
    assertEquals(listOf(uuid(1), uuid(3)), around.map { it.place.placeId })
    assertEquals(0.0, around[0].distanceMeters, 0.01)
    assertTrue(around[1].distanceMeters in 140.0..160.0)
  }

  @Test
  fun loadNamedPlacesNear_carriesNameAndGoogleInfo() = runTest {
    coEvery { placeDao.getNamedPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      NamedPlaceRow(uuid(7), "自宅", 35.0, 139.0, "gp-7", "Google の名前", "住所", 35.1, 139.1, "cafe", "カフェ・喫茶"),
    )

    val named = queries.loadNamedPlacesNear(35.0, 139.0).single()

    assertEquals("自宅", named.name)
    assertEquals("Google の名前", named.googleName)
    assertEquals("gp-7", named.googlePlaceId)
    assertEquals("cafe", named.category?.code)
    assertEquals(35.1, named.googleLatitude!!, 0.0)
  }
}
