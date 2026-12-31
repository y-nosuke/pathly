package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.track.Photo
import com.pathly.domain.track.PhotoArea
import com.pathly.domain.track.PhotoPlace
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

    assertEquals(listOf(10L, 20L), result.added.map { it.takenAt?.epochSecond })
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

  private fun undated(id: Long) = Photo(uuid(id), uuid(1), null, null, "hash$id")

  @Test
  fun unknownTime_isNumberedInAddedOrder() {
    val track = testTrack(photos = emptyList())

    track.addPhotos(listOf(undated(8), undated(9)))
    track.addPhotos(listOf(undated(7)))

    assertEquals(listOf(uuid(8) to 0, uuid(9) to 1, uuid(7) to 2), track.photos.map { it.id to it.position })
  }

  @Test
  fun movingUnknownTime_appendsToThePlace_keepingTheGivenOrder() {
    val dated = Photo(uuid(5), uuid(1), null, Instant.ofEpochSecond(20), "dated")
    val track = testTrack(photos = listOf(dated, undated(8), undated(9)))
    val place = PhotoPlace(PhotoArea.AFTER_STOP, uuid(2))

    track.movePhotos(listOf(uuid(9), uuid(8), uuid(5)), place)

    // 撮影日時のある写真は動かさない。
    assertEquals(listOf(dated, undated(9).copy(area = place.area, stopId = place.stopId, position = 1), undated(8).copy(area = place.area, stopId = place.stopId, position = 2)), track.photos)

    track.movePhotos(listOf(uuid(9)), null)

    assertEquals(listOf(null, null), track.photos.first { it.id == uuid(9) }.let { listOf(it.area, it.stopId) })
  }

  @Test
  fun settingStopOfUnknownTime_putsItUnderThatStop() {
    val track = testTrack(photos = listOf(undated(8)))

    track.setPhotoStop(uuid(8), uuid(2))

    assertEquals(PhotoPlace(PhotoArea.AT_STOP, uuid(2)), track.photos.single().place)
  }
}
