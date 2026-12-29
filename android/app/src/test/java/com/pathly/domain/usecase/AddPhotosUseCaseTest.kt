package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.photo.Photo
import com.pathly.testing.uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** 選んだ写真を経路に追加する。→ docs/specs/photos.md の「追加する」 */
class AddPhotosUseCaseTest {

  private val store = FakePhotoStore()
  private val gallery = object : PhotoGallery {
    override fun access() = PhotoAccess.NONE
    override suspend fun takenBetween(from: Instant, to: Instant) = emptyList<GalleryPhoto>()
    override suspend fun takenAt(uri: String): Instant? = if (uri == "known") Instant.ofEpochSecond(20) else null
  }
  private val addPhotos = AddPhotosUseCase(gallery, store)

  @Test
  fun stagesCandidatesAndPicked_withTheStop_andCountsUnknownTime() = runTest {
    val result = addPhotos(uuid(1), listOf(GalleryPhoto("candidate", Instant.ofEpochSecond(10))), listOf("known", "unknown"), uuid(2), emptyList())

    assertEquals(listOf(10L, 20L), result.added.map { it.takenAt.epochSecond })
    assertEquals(listOf(uuid(2), uuid(2)), result.added.map { it.stopId })
    assertEquals(1, result.unknownTime)
    // 下書きを作るだけで、経路にはまだ入らない。
    assertEquals(emptyList<Any>(), store.observeOfTrack(uuid(1)).first())
  }

  @Test
  fun alreadyAdded_fromStopRow_isReportedInsteadOfStagedAgain() = runTest {
    val current = Photo(uuid(9), uuid(1), null, Instant.ofEpochSecond(20), "known")

    val result = addPhotos(uuid(1), emptyList(), listOf("known"), uuid(2), listOf(current))

    assertEquals(AddPhotosResult(alreadyAdded = listOf(current.id)), result)
  }

  @Test
  fun onlyUnknownTime_addsNothing() = runTest {
    val result = addPhotos(uuid(1), emptyList(), listOf("unknown"), null, emptyList())

    assertEquals(AddPhotosResult(unknownTime = 1), result)
  }
}
