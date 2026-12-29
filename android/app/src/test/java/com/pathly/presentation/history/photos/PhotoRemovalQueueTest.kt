package com.pathly.presentation.history.photos

import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.photo.Photo
import com.pathly.testing.uuid
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import kotlin.uuid.Uuid

/** 写真を外すのは、取り消せる間だけ待つ。→ docs/specs/photos.md の「経路詳細での見え方」 */
class PhotoRemovalQueueTest {

  private val store = FakePhotoStore().apply {
    put(Photo(uuid(1), uuid(100), null, Instant.EPOCH), Photo(uuid(2), uuid(100), null, Instant.EPOCH))
  }

  private fun TestScope.queue() = PhotoRemovalQueue(store).also { it.scope = this }

  @Test
  fun undo_keepsThePhoto() = runTest {
    val queue = queue()
    queue.request(uuid(1))
    assertEquals(setOf(uuid(1)), queue.hiddenIds.value)

    queue.undo()
    queue.commit()
    advanceUntilIdle()

    assertEquals(emptySet<Uuid>(), queue.hiddenIds.value)
    assertEquals(emptyList<Uuid>(), store.deletedImages)
  }

  @Test
  fun commit_removes_andNextRequestCommitsThePrevious() = runTest {
    val queue = queue()
    queue.request(uuid(1))
    queue.request(uuid(2))
    advanceUntilIdle()
    assertEquals(listOf(uuid(1)), store.deletedImages)

    queue.commitNow()

    assertEquals(listOf(uuid(1), uuid(2)), store.deletedImages)
    // 外した写真は隠したまま（古い一覧で一瞬戻らないように）。
    assertEquals(setOf(uuid(1), uuid(2)), queue.hiddenIds.value)
  }
}
