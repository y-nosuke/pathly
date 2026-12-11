package com.pathly.data.repository

import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.domain.model.DetectedStop
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.shared.PlaceId
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/** 立ち寄りの場所を決める・片付けるつなぎ（[RoomStopPlaces]。#367 で場所の集約へ移す）。 */
class RoomStopPlacesTest : PlaceStopRepositoryTestBase() {

  private suspend fun manual(name: String?, googlePlaceId: String?, googleName: String? = null, forceNewPlace: Boolean = false) = stopPlaces.placeForManualStop(35.0, 139.0, name, googlePlaceId, googleName, forceNewPlace)

  @Test
  fun placeForCandidate_reusesExistingPlaceOfSameFacility() = runTest {
    // 候補が施設 ID を持っているなら、座標が 30m 離れていても既存の place を再利用する
    // （同じ施設の 2 つ目を作らない → adr/0025）。
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-zoo") } returns 7L
    coEvery { placeResolutionDao.getByPlace(7L) } returns PlaceResolutionEntity(7L, Date(0))
    coEvery { placeDao.getUnresolvedPlacesForTrack(1L) } returns emptyList()

    val candidate = StopCandidate(
      detected = DetectedStop(35.0, 139.0, Date(0), Date(240_000), pointCount = 5),
      name = "動物園",
      googlePlaceId = "gp-zoo",
      googleLatitude = 35.7,
      googleLongitude = 139.7,
    )
    val placeId = stopPlaces.placeForCandidate(candidate)

    // 新しい place は作らず、訪問だけ足す。
    coVerify(exactly = 0) { placeDao.insert(any()) }
    assertEquals(PlaceId(7L), placeId)
    // 既に解決済みの place なので、施設情報を焼き直さない。
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
  }

  @Test
  fun placeForCandidate_bakesInGoogleDataOfNewPlace() = runTest {
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList()
    coEvery { placeDao.insert(any()) } returns 10L
    coEvery { placeResolutionDao.getByPlace(10L) } returns null
    coEvery { googlePlaceDao.getByPlace(10L) } returns null
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0)
    // 検出時に名前を焼き込むので、命名のための Places 呼び出しは不要。
    coEvery { placeDao.getUnresolvedPlacesForTrack(1L) } returns emptyList()

    val candidate = StopCandidate(
      detected = DetectedStop(35.0, 139.0, Date(0), Date(240_000), pointCount = 5),
      name = "カフェ",
      address = "住所",
      googlePlaceId = "gp-1",
    )
    val placeId = stopPlaces.placeForCandidate(candidate)

    assertEquals(PlaceId(10L), placeId)
    // 検出時に引いた Google データは google_places に焼き込む（places.name はユーザー名専用）。
    coVerify {
      googlePlaceDao.upsert(
        match { it.placeId == 10L && it.googlePlaceId == "gp-1" && it.name == "カフェ" && it.address == "住所" },
      )
    }
    coVerify { placeResolutionDao.upsert(match { it.placeId == 10L }) }
    coVerify(exactly = 0) { resolver.resolve(any(), any()) }
  }

  @Test
  fun placeForManualStop_typedName_setsNameAndMarksResolved() = runTest {
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList() // findOrCreatePlace で新規作成
    coEvery { placeDao.insert(any()) } returns 10L
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0)
    coEvery { placeResolutionDao.getByPlace(10L) } returns null

    val placeId = manual("手動カフェ", null)

    assertEquals(PlaceId(10L), placeId)
    // 手入力の名前はユーザー名として未命名の place に焼き込む。googlePlaceId は無いので google_places は作らない。
    coVerify { placeDao.updateName(10L, "手動カフェ", any()) }
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
    // 手動追加は「ユーザーが決めた」印として解決ログを残す（自動命名で上書きさせない）。
    coVerify { placeResolutionDao.upsert(match { it.placeId == 10L }) }
    coVerify(exactly = 0) { resolver.resolve(any(), any()) }
  }

  @Test
  fun placeForManualStop_poi_bakesInNameAndGooglePlaceId() = runTest {
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList()
    coEvery { placeDao.insert(any()) } returns 10L
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0)
    coEvery { placeResolutionDao.getByPlace(10L) } returns null
    coEvery { googlePlaceDao.getByPlace(10L) } returns null
    // その googlePlaceId の place はまだ無い → ID 同定で新規作成される。
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-9") } returns null

    manual("スタバ", "gp-9")

    // 手入力名はユーザー名（places.name）。POI 由来の googlePlaceId は google_places に控える。
    coVerify { placeDao.updateName(10L, "スタバ", any()) }
    coVerify { googlePlaceDao.upsert(match { it.placeId == 10L && it.googlePlaceId == "gp-9" }) }
    coVerify { placeResolutionDao.upsert(match { it.placeId == 10L }) }
    coVerify(exactly = 0) { resolver.resolve(any(), any()) }
  }

  @Test
  fun placeForManualStop_poiName_goesToGooglePlacesNotPlaceName() = runTest {
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList()
    coEvery { placeDao.insert(any()) } returns 10L
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0)
    coEvery { placeResolutionDao.getByPlace(10L) } returns null
    coEvery { googlePlaceDao.getByPlace(10L) } returns null
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-9") } returns null

    // POI の名前をそのまま使った（自分では入力していない）ケース。
    manual(null, "gp-9", googleName = "スタバ")

    // Google が付けた名前は google_places.name へ。places.name（自分で付けた名前）は空のまま。
    coVerify { googlePlaceDao.upsert(match { it.placeId == 10L && it.googlePlaceId == "gp-9" && it.name == "スタバ" }) }
    coVerify(exactly = 0) { placeDao.updateName(any(), any(), any()) }
  }

  @Test
  fun placeForManualStop_ownNameOnFacility_keepsBothNamesAndTheLink() = runTest {
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList()
    coEvery { placeDao.insert(any()) } returns 10L
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0)
    coEvery { placeResolutionDao.getByPlace(10L) } returns null
    coEvery { googlePlaceDao.getByPlace(10L) } returns null
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-9") } returns null

    // 「スタバだけど自分は休憩と呼ぶ」。列が分かれているので両立する。
    manual("休憩", "gp-9", googleName = "スタバ")

    coVerify { placeDao.updateName(10L, "休憩", any()) }
    // 名前を変えても施設との紐付けは外さない（カテゴリ・住所・施設ページが残る）。
    coVerify { googlePlaceDao.upsert(match { it.placeId == 10L && it.googlePlaceId == "gp-9" && it.name == "スタバ" }) }
  }

  @Test
  fun placeForManualStop_poiAlreadyRegistered_reusesPlaceByGoogleId() = runTest {
    // 既に同じ googlePlaceId の place(77) がある → 施設の同一性で再利用し、新規作成しない。
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-9") } returns 77L
    coEvery { placeDao.getById(77L) } returns
      PlaceEntity(id = 77L, name = "スタバ", latitude = 35.0, longitude = 139.0, source = "USER")
    coEvery { placeResolutionDao.getByPlace(77L) } returns PlaceResolutionEntity(77L, Date(0))

    val placeId = manual("スタバ", "gp-9")

    assertEquals(PlaceId(77L), placeId)
    coVerify(exactly = 0) { placeDao.insert(any()) } // 座標で新規作成しない（ID同定で再利用）
  }

  @Test
  fun placeForManualStop_noName_leavesUnnamedButMarksResolved() = runTest {
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList()
    coEvery { placeDao.insert(any()) } returns 10L
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0)
    coEvery { placeResolutionDao.getByPlace(10L) } returns null

    manual(null, null)

    // 名前無しの手動追加は place を未命名のまま残すが、自動命名で近くの別施設名に化けないよう
    // 解決ログは残す（未命名のまま維持。あとで手動「場所を取得」で命名可）。
    coVerify(exactly = 0) { placeDao.updateName(any(), any(), any()) }
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
    coVerify { placeResolutionDao.upsert(match { it.placeId == 10L }) }
  }

  @Test
  fun placeForManualStop_reusesNearbyPlace_doesNotOverwriteExistingName() = runTest {
    // すぐ近く（同座標）に命名済みの place がある → 再利用し、名前は上書きしない。
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns listOf(
      PlaceEntity(id = 7L, name = "自宅", latitude = 35.0, longitude = 139.0),
    )
    coEvery { placeDao.getById(7L) } returns PlaceEntity(id = 7L, name = "自宅", latitude = 35.0, longitude = 139.0)
    coEvery { placeResolutionDao.getByPlace(7L) } returns null

    val placeId = manual("別名", null)

    assertEquals(PlaceId(7L), placeId)
    coVerify(exactly = 0) { placeDao.insert(any()) } // 新規作成しない
    coVerify(exactly = 0) { placeDao.updateName(any(), any(), any()) } // 命名済みは守る
  }

  @Test
  fun placeForChoice_chosenPoi_findsPlaceByFacilityAndBakesIt() = runTest {
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-9") } returns null
    coEvery { placeDao.getInBounds(any(), any(), any(), any()) } returns emptyList()
    coEvery { placeDao.insert(any()) } returns 88L
    coEvery { googlePlaceDao.getByPlace(88L) } returns null
    coEvery { placeResolutionDao.getByPlace(88L) } returns null

    val chosen = PlaceSearchResult("gp-9", "日高屋", "住所", PlaceCategory("chinese_restaurant", "中華料理"), 35.02, 139.02)
    val placeId = stopPlaces.placeForChoice(chosen)

    assertEquals(PlaceId(88L), placeId)
    coVerify { googlePlaceDao.upsert(match { it.placeId == 88L && it.googlePlaceId == "gp-9" }) }
    coVerify { placeResolutionDao.upsert(match { it.placeId == 88L }) }
  }

  @Test
  fun newNamedPlaceAt_createsUserPlaceAtOldCoordinate() = runTest {
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.5, longitude = 139.5, source = "DETECTED")
    coEvery { placeDao.insert(any()) } returns 88L

    val placeId = stopPlaces.newNamedPlaceAt(PlaceId(10L), "日高屋")

    // 手入力名は新しい USER 場所として作る（座標同定せず分離）。
    assertEquals(PlaceId(88L), placeId)
    coVerify { placeDao.insert(match { it.name == "日高屋" && it.source == "USER" && it.latitude == 35.5 }) }
    coVerify(exactly = 0) { placeDao.getInBounds(any(), any(), any(), any()) }
  }

  @Test
  fun isDisposable_onlyUnusedDetectedPlace() = runTest {
    coEvery { placeDao.getById(10L) } returns PlaceEntity(id = 10L, latitude = 35.0, longitude = 139.0, source = "DETECTED")
    coEvery { placeDao.getById(11L) } returns PlaceEntity(id = 11L, latitude = 35.0, longitude = 139.0, source = "USER")
    coEvery { placeDao.getById(12L) } returns PlaceEntity(id = 12L, latitude = 35.0, longitude = 139.0, source = "DETECTED")
    coEvery { placeDao.getById(13L) } returns PlaceEntity(id = 13L, latitude = 35.0, longitude = 139.0, source = "DETECTED")
    coEvery { stopDao.countByPlace(any()) } returns 0
    coEvery { stopDao.countByPlace(12L) } returns 1
    coEvery { wishlistDao.countByPlace(any()) } returns 0
    coEvery { wishlistDao.countByPlace(13L) } returns 1

    assertTrue(stopPlaces.isDisposable(PlaceId(10L)))
    assertFalse("ユーザーが作った場所は残す", stopPlaces.isDisposable(PlaceId(11L)))
    assertFalse("ほかの立ち寄りが使う場所は残す", stopPlaces.isDisposable(PlaceId(12L)))
    assertFalse("行きたいの場所は残す", stopPlaces.isDisposable(PlaceId(13L)))
    assertFalse("無い場所", stopPlaces.isDisposable(PlaceId(99L)))
  }

  @Test
  fun placeForManualStop_forceNewPlace_insertsNewPlaceWithoutCoordinateDedup() = runTest {
    coEvery { placeDao.insert(any()) } returns 42L

    val placeId = manual(null, null, forceNewPlace = true)

    // 座標同定（近傍30mの再利用）を通らず、新しい place を挿入する。
    coVerify { placeDao.insert(match { it.latitude == 35.0 && it.longitude == 139.0 }) }
    coVerify(exactly = 0) { placeDao.getInBounds(any(), any(), any(), any()) }
    assertEquals(PlaceId(42L), placeId)
  }
}
