package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.PlaceSearchRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WishlistRepositoryImplTest {

  private val wishlistFulfillmentDao = mockk<WishlistFulfillmentDao>(relaxed = true)
  private val placeDao = mockk<PlaceDao>(relaxed = true)
  private val googlePlaceDao = mockk<GooglePlaceDao>(relaxed = true)
  private val stopDao = mockk<StopDao>(relaxed = true)
  private val placeRepository = mockk<PlaceRepository>(relaxed = true)
  private val placeSearchRepository = mockk<PlaceSearchRepository>(relaxed = true)
  private val repository = WishlistRepositoryImpl(
    wishlistFulfillmentDao,
    placeDao,
    googlePlaceDao,
    stopDao,
    placeRepository,
    placeSearchRepository,
  )

  // 施設の紐付け・登録の名前と施設情報の書き込みは場所の集約へ、登録する場所を見つける・作るのは場所の確保へ移った
  // （→ PlaceEditUseCaseTest・PlaceAllocationTest）。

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
