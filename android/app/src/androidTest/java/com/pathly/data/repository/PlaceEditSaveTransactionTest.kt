package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.places.PlacesNameResolver
import com.pathly.data.places.PlacesTextSearcher
import com.pathly.domain.model.Priority
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.WishlistRepository
import com.pathly.domain.usecase.PlaceEditUseCase
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * 場所の編集の保存が 1 つのトランザクションで入ることを、Room の実 DB で確かめる
 * （→ adr/0066・docs/specs/places.md の「編集して保存する」）。
 *
 * 途中の書き込み（行きたいに入れる）で失敗させ、その前に書いた名前・メモも戻ることを見る。
 */
@RunWith(AndroidJUnit4::class)
class PlaceEditSaveTransactionTest {

  private lateinit var database: PathlyDatabase
  private lateinit var wishlistRepository: WishlistRepositoryImpl
  private var placeId = 0L

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    val session = PlaceStopSession()
    val resolver = PlacesNameResolver(context)
    val placeOperations = PlaceOperations(
      database.placeDao(),
      database.stopDao(),
      database.placeResolutionDao(),
      database.googlePlaceDao(),
      database.googlePlaceCategoryDao(),
      database.wishlistDao(),
      database.visitedPlaceDao(),
      database.wishlistFulfillmentDao(),
      database.planDao(),
      resolver,
      session,
    )
    val placeRepository = PlaceRepositoryImpl(
      database.placeDao(),
      database.placeResolutionDao(),
      database.placeMergeDao(),
      resolver,
      placeOperations,
      session,
      PlanHistory(database.planDao()),
    )
    wishlistRepository = WishlistRepositoryImpl(
      database.wishlistDao(),
      database.visitedPlaceDao(),
      database.wishlistFulfillmentDao(),
      database.placeDao(),
      database.placeResolutionDao(),
      database.googlePlaceDao(),
      database.googlePlaceCategoryDao(),
      database.stopDao(),
      database.planDao(),
      placeRepository,
      PlacesTextSearcher(context),
      PlanHistory(database.planDao()),
    )
    placeId = database.placeDao().insert(PlaceEntity(name = "前の名前", latitude = 35.0, longitude = 139.0, note = "前のメモ"))
  }

  @After
  fun tearDown() {
    database.close()
  }

  // saveEdits は PlaceRepository を使わない。
  private fun useCase(repository: WishlistRepository = wishlistRepository) = PlaceEditUseCase(repository, mockk<PlaceRepository>(), RoomTransactionRunner(database))

  @Test
  fun `途中の書き込みで失敗したら どの項目も保存されない`() = runTest {
    val item = requireNotNull(wishlistRepository.getPlace(placeId))
    // 名前・メモを書いた後の、行きたいに入れるところで失敗させる。
    val failing = object : WishlistRepository by wishlistRepository {
      override suspend fun addToWishlist(placeId: Long, priority: Priority): Long = throw IOException("書けなかった")
    }

    val thrown = runCatching {
      useCase(failing).saveEdits(item, name = "後の名前", note = "後のメモ", wishlist = true, priority = Priority.HIGH, visited = true)
    }.exceptionOrNull()

    assertTrue(thrown is IOException)
    val after = requireNotNull(wishlistRepository.getPlace(placeId))
    assertEquals("前の名前", after.place.name)
    assertEquals("前のメモ", after.note)
    assertNull(after.wishlistId)
    assertEquals(false, after.isManuallyVisited)
  }

  @Test
  fun `失敗しなければ 全部の項目が保存される`() = runTest {
    val item = requireNotNull(wishlistRepository.getPlace(placeId))

    useCase().saveEdits(item, name = "後の名前", note = "後のメモ", wishlist = true, priority = Priority.HIGH, visited = true)

    val after = requireNotNull(wishlistRepository.getPlace(placeId))
    assertEquals("後の名前", after.place.name)
    assertEquals("後のメモ", after.note)
    assertNotNull(after.wishlistId)
    assertEquals(Priority.HIGH, after.priority)
    assertEquals(true, after.isManuallyVisited)
  }
}
