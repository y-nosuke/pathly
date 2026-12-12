package com.pathly.data.repository

import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「今ここを立ち寄り」で選んだ場所を見つける・作る（[RoomStopPlaces.placeForLiveStop]）。 */
class RoomStopPlacesLiveStopTest : PlaceStopRepositoryTestBase() {

  @Test
  fun placeForLiveStop_newPlace_isMarkedCreated_andNamed() = runTest {
    val stored = storePlaces()
    coEvery { placeResolutionDao.getByPlace(any()) } returns null

    val allocated = stopPlaces.placeForLiveStop(35.0, 139.0, "売店", null, null)

    assertEquals(stored.single().id, allocated.placeId.value)
    assertTrue("この立ち寄り中のために作った（選び直す・やめるときに片付ける）", allocated.created)
    coVerify { placeResolutionDao.upsert(match { it.placeId == stored.single().id }) }
  }

  // 名前も施設も選ばなかったときは、解決ログを書かない（あとで自動で名前が付く）。
  @Test
  fun placeForLiveStop_withoutNameOrFacility_leavesPlaceForAutoNaming() = runTest {
    storePlaces()
    coEvery { placeResolutionDao.getByPlace(any()) } returns null

    stopPlaces.placeForLiveStop(35.0, 139.0, null, null, null)

    coVerify(exactly = 0) { placeResolutionDao.upsert(any()) }
  }
}
