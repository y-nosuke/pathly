package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.track.Photo
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** 選んだ写真を経路に追加する。→ docs/specs/photos.md の「追加する」 */
class AddPhotosUseCaseTest {

  private val store = FakePhotoStore()
  private val addPhotos = AddPhotosUseCase(store)

  @Test
  fun stagesSelected_withTheStop() = runTest {
    val selected = listOf(GalleryPhoto("a", Instant.ofEpochSecond(10)), GalleryPhoto("b", Instant.ofEpochSecond(20)))

    val result = addPhotos(uuid(1), selected, uuid(2), emptyList())

    assertEquals(listOf(10L, 20L), result.added.map { it.takenAt.epochSecond })
    assertEquals(listOf(uuid(2), uuid(2)), result.added.map { it.stopId })
    // 下書きを作るだけで、経路にはまだ入らない。
    assertEquals(emptyList<Any>(), store.observeOfTrack(uuid(1)).first())
  }

  @Test
  fun applyingTheAddToPhotosAlreadySaved_doesNotDuplicate() {
    val photo = Photo(uuid(9), uuid(1), null, Instant.ofEpochSecond(20), "known")

    val track = testTrack(photos = listOf(photo))

    track.addPhotos(listOf(photo))

    assertEquals(listOf(photo), track.photos)
  }

  @Test
  fun alreadyAdded_fromStopRow_isReportedInsteadOfStagedAgain() = runTest {
    val current = Photo(uuid(9), uuid(1), null, Instant.ofEpochSecond(20), "known")

    val result = addPhotos(uuid(1), listOf(GalleryPhoto("known", current.takenAt)), uuid(2), listOf(current))

    assertEquals(AddPhotosResult(alreadyAdded = listOf(current.id)), result)
  }
}
