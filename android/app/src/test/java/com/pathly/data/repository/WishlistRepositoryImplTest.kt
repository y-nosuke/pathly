package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.VisitedPlaceDao
import com.pathly.data.local.dao.WishlistDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.domain.model.PlaceRegistration
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.PlaceSearchRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class WishlistRepositoryImplTest {

  private val wishlistDao = mockk<WishlistDao>(relaxed = true)
  private val visitedPlaceDao = mockk<VisitedPlaceDao>(relaxed = true)
  private val wishlistFulfillmentDao = mockk<WishlistFulfillmentDao>(relaxed = true)
  private val placeDao = mockk<PlaceDao>(relaxed = true)
  private val placeResolutionDao = mockk<PlaceResolutionDao>(relaxed = true)
  private val googlePlaceDao = mockk<GooglePlaceDao>(relaxed = true)
  private val stopDao = mockk<StopDao>(relaxed = true)
  private val planDao = mockk<PlanDao>(relaxed = true)
  private val placeRepository = mockk<PlaceRepository>(relaxed = true)
  private val placeSearchRepository = mockk<PlaceSearchRepository>(relaxed = true)
  private val repository = WishlistRepositoryImpl(
    wishlistDao,
    visitedPlaceDao,
    wishlistFulfillmentDao,
    placeDao,
    placeResolutionDao,
    googlePlaceDao,
    stopDao,
    planDao,
    placeRepository,
    placeSearchRepository,
    mockk<PlanHistory>(relaxed = true),
  )

  @Test
  fun deletePlace_snapshotsThenDeletes_andUndoRestoresPlaceWishlistResolutionAndGoogle() = runTest {
    val place = PlaceEntity(id = 7L, name = "カフェ", latitude = 35.0, longitude = 139.0)
    val wishlist = WishlistEntity(id = 3L, placeId = 7L, priority = 1)
    val resolution = PlaceResolutionEntity(7L, Date(0L))
    val google = GooglePlaceEntity(7L, "gp-x", "カフェ", "住所")
    coEvery { placeDao.getById(7L) } returns place
    coEvery { wishlistDao.getByPlaceId(7L) } returns wishlist
    coEvery { placeResolutionDao.getByPlace(7L) } returns resolution
    coEvery { googlePlaceDao.getByPlace(7L) } returns google

    repository.deletePlace(7L)
    coVerify { placeDao.deleteById(7L) }

    val undone = repository.undoLastPlaceDeletion()

    assertTrue(undone)
    // 元IDのまま place → Google データ → 解決ログ → wishlist の順に復元する。
    coVerify { placeDao.insert(place) }
    coVerify { googlePlaceDao.upsert(google) }
    coVerify { placeResolutionDao.upsert(resolution) }
    coVerify { wishlistDao.insert(wishlist) }
  }

  @Test
  fun deletePlace_withoutWishlistOrResolution_restoresPlaceOnly() = runTest {
    val place = PlaceEntity(id = 8L, latitude = 35.0, longitude = 139.0)
    coEvery { placeDao.getById(8L) } returns place
    coEvery { wishlistDao.getByPlaceId(8L) } returns null
    coEvery { placeResolutionDao.getByPlace(8L) } returns null
    coEvery { googlePlaceDao.getByPlace(8L) } returns null

    repository.deletePlace(8L)
    repository.undoLastPlaceDeletion()

    coVerify { placeDao.insert(place) }
    coVerify(exactly = 0) { wishlistDao.insert(any()) }
    coVerify(exactly = 0) { placeResolutionDao.upsert(any()) }
    coVerify(exactly = 0) { googlePlaceDao.upsert(any()) }
  }

  @Test
  fun deletePlace_missingPlace_isNoOp() = runTest {
    coEvery { placeDao.getById(9L) } returns null

    repository.deletePlace(9L)

    coVerify(exactly = 0) { placeDao.deleteById(any()) }
    assertFalse(repository.undoLastPlaceDeletion()) // 控えが無いので何もしない
  }

  @Test
  fun undoLastPlaceDeletion_withoutPriorDeletion_returnsFalse() = runTest {
    assertFalse(repository.undoLastPlaceDeletion())
  }

  // 施設の紐付け・登録の名前と施設情報の書き込みは場所の集約へ移った（→ PlaceEditUseCaseTest・RoomPlaceRepositoryTest）。
  // ここに残るのは、登録する場所を見つける・作るところだけ。

  @Test
  fun findOrCreatePlaceForRegistration_withGooglePlaceId_identifiesByFacility() = runTest {
    coEvery { placeRepository.findOrCreateByGooglePlaceId("gp-42", 35.65, 139.9, PlaceSource.USER) } returns (7L to true)

    val registration = repository.findOrCreatePlaceForRegistration(35.65, 139.9, googlePlaceId = "gp-42", forceNewPlace = false)

    assertEquals(PlaceRegistration(7L, alreadyExisted = true), registration)
    coVerify(exactly = 0) { placeDao.insert(any()) }
  }

  @Test
  fun findOrCreatePlaceForRegistration_forceNew_insertsUserPlace() = runTest {
    coEvery { placeDao.insert(any()) } returns 9L

    val registration = repository.findOrCreatePlaceForRegistration(35.0, 139.0, googlePlaceId = null, forceNewPlace = true)

    assertEquals(PlaceRegistration(9L, alreadyExisted = false), registration)
    coVerify { placeDao.insert(match { it.source == PlaceSource.USER.name && it.latitude == 35.0 }) }
    coVerify(exactly = 0) { placeRepository.findOrCreatePlace(any(), any(), any()) }
  }

  @Test
  fun isFacilityNamed_onlyWhenAPlaceHoldsTheFacilityWithAName() = runTest {
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-none") } returns null
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-unnamed") } returns 1L
    coEvery { googlePlaceDao.getByPlace(1L) } returns GooglePlaceEntity(1L, "gp-unnamed", name = null)
    coEvery { googlePlaceDao.getPlaceIdByGoogleId("gp-named") } returns 2L
    coEvery { googlePlaceDao.getByPlace(2L) } returns GooglePlaceEntity(2L, "gp-named", name = "清瀧神社")

    assertFalse(repository.isFacilityNamed("gp-none"))
    assertFalse(repository.isFacilityNamed("gp-unnamed"))
    assertTrue(repository.isFacilityNamed("gp-named"))
  }
}
