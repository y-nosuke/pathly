package com.pathly.data.repository

import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.RegisteredPlaceRow
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.PlaceSource
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceRepositoryImplTest : PlaceStopRepositoryTestBase() {

  @Test
  fun resolveUnresolvedNames_countsPlacesSkippedBecauseFacilityIsTaken() = runTest {
    // 「押しても何も起きない」を画面で伝えられるよう、付けられなかった件数を返す（→ adr/0025）。
    coEvery { placeDao.getPlacesWithoutGoogleIdForTrack(1L) } returns listOf(
      PlaceEntity(id = 31L, name = "いつもの神社", latitude = 35.0, longitude = 139.0, source = PlaceSource.DETECTED.name),
    )
    coEvery { resolver.resolve(any(), any()) } returns
      PlacesNameResolver.Outcome.Found("神社", "住所", null, "gp-same", 35.7, 139.7)
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-same") } returns 7L

    assertEquals(1, places.resolveUnresolvedNames(1L))
    // どの施設とぶつかったかを記録し、確認待ちとして出す（→ adr/0037）。施設情報は付けない。
    coVerify { placeResolutionDao.upsert(match { it.sameFacilityGooglePlaceId == "gp-same" && !it.keptSeparate }) }
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
  }

  @Test
  fun resolveUnresolvedNames_noMatch_recordsNullRow() = runTest {
    coEvery { placeDao.getPlacesWithoutGoogleIdForTrack(1L) } returns listOf(
      PlaceEntity(id = 5L, latitude = 35.0, longitude = 139.0),
    )
    coEvery { resolver.resolve(any(), any()) } returns PlacesNameResolver.Outcome.NoMatch

    places.resolveUnresolvedNames(1L)

    coVerify { placeResolutionDao.upsert(match { it.placeId == 5L }) }
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
  }

  @Test
  fun resolveUnresolvedNames_offline_recordsNoRow() = runTest {
    coEvery { placeDao.getPlacesWithoutGoogleIdForTrack(1L) } returns listOf(
      PlaceEntity(id = 6L, latitude = 35.0, longitude = 139.0),
    )
    coEvery { resolver.resolve(any(), any()) } returns PlacesNameResolver.Outcome.NotAttempted

    places.resolveUnresolvedNames(1L)

    // 未実施は行を作らない（後でキャッチアップ）。
    coVerify(exactly = 0) { placeResolutionDao.upsert(any()) }
  }

  @Test
  fun resolveAllUnresolvedNames_propagatesFailure_soCallerCanRetry() = runTest {
    // ここで例外を握り潰すと、WorkManager は「成功」と受け取って再試行しない。
    // オンライン復帰後のキャッチアップが目的なので、失敗は呼び出し元まで伝える必要がある。
    coEvery { placeDao.getUnresolvedPlaces() } throws IllegalStateException("db down")

    val thrown = runCatching { places.resolveAllUnresolvedNames() }.exceptionOrNull()

    assertTrue("呼び出し元へ例外が伝わる（実際は $thrown）", thrown is IllegalStateException)
  }

  @Test
  fun resolveAllUnresolvedNames_whenResolverFails_propagates() = runTest {
    coEvery { placeDao.getUnresolvedPlaces() } returns listOf(
      PlaceEntity(id = 30L, latitude = 35.0, longitude = 139.0),
    )
    coEvery { resolver.resolve(any(), any()) } throws IllegalStateException("network down")

    val thrown = runCatching { places.resolveAllUnresolvedNames() }.exceptionOrNull()

    assertTrue("解決中の失敗も伝わる（実際は $thrown）", thrown is IllegalStateException)
  }

  @Test
  fun resolveAllUnresolvedNames_resolvesEachUnresolvedPlaceAndKeepsAnchor() = runTest {
    coEvery { placeDao.getUnresolvedPlaces() } returns listOf(
      PlaceEntity(id = 30L, latitude = 35.0, longitude = 139.0),
    )
    coEvery { resolver.resolve(35.0, 139.0) } returns
      PlacesNameResolver.Outcome.Found("神社", "住所", PlaceCategory("shinto_shrine", "神社"), "gp-30", 35.7, 139.7)

    places.resolveAllUnresolvedNames()

    // 施設の座標は google_places に入れる（表示用）。places のアンカーは動かさない（adr/0023）。
    coVerify {
      googlePlaceDao.upsert(
        match {
          it.placeId == 30L &&
            it.googlePlaceId == "gp-30" &&
            it.name == "神社" &&
            it.latitude == 35.7 &&
            it.longitude == 139.7
        },
      )
    }
    coVerify { placeResolutionDao.upsert(match { it.placeId == 30L }) }
  }

  @Test
  fun resolve_whenSameFacilityAlreadyHasPlace_mergesThroughTheUseCase() = runTest {
    // 座標では見つけられなかったが、解決したら既存 place と同じ施設だった → そちらへ寄せる。
    // 聞かずにまとめてよいかの判断（中身・計画）と付け替えは MergePlacesUseCase（→ MergePlacesUseCaseTest・PlaceTest）。
    coEvery { placeDao.getUnresolvedPlaces() } returns listOf(
      PlaceEntity(id = 30L, latitude = 35.0, longitude = 139.0, source = PlaceSource.DETECTED.name),
    )
    coEvery { resolver.resolve(any(), any()) } returns
      PlacesNameResolver.Outcome.Found("神社", "住所", null, "gp-same", 35.7, 139.7)
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-same") } returns 7L
    coEvery { mergePlaces.mergeWithoutAsking(any(), 30L, 7L) } returns true

    places.resolveAllUnresolvedNames()

    coVerify { mergePlaces.mergeWithoutAsking(any(), 30L, 7L) }
    // 新しい行に Google データは書かない（寄せ先が既に持っている）。
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
    coVerify(exactly = 0) { placeResolutionDao.upsert(match { it.placeId == 30L }) }
  }

  @Test
  fun resolve_whenTheUseCaseRefusesToMerge_keepsThePlaceWithoutFacility() = runTest {
    // 名前を付けた・計画に入れた場所は聞かずにはまとめない（→ adr/0037）。
    coEvery { placeDao.getUnresolvedPlaces() } returns listOf(
      PlaceEntity(id = 31L, name = "いつもの神社", latitude = 35.0, longitude = 139.0, source = PlaceSource.DETECTED.name),
    )
    coEvery { resolver.resolve(any(), any()) } returns
      PlacesNameResolver.Outcome.Found("神社", "住所", null, "gp-same", 35.7, 139.7)
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-same") } returns 7L
    coEvery { mergePlaces.mergeWithoutAsking(any(), 31L, 7L) } returns false

    places.resolveAllUnresolvedNames()

    // 寄せられないうえに同じ施設を2つ持たせるわけにもいかないので、施設情報は付けない（→ adr/0025）。
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
    // 同じ問い合わせを繰り返さないよう、確認待ちとして解決記録は残す。
    coVerify { placeResolutionDao.upsert(match { it.placeId == 31L && it.sameFacilityGooglePlaceId == "gp-same" }) }
  }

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
