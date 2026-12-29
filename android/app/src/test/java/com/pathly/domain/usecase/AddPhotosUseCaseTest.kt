package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.FakePhotoStore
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
  fun addsCandidatesAndPicked_withTheStop_andCountsUnknownTime() = runTest {
    val result = addPhotos(uuid(1), listOf(GalleryPhoto("candidate", Instant.ofEpochSecond(10))), listOf("known", "unknown"), uuid(2))

    assertEquals(AddPhotosResult(added = 2, unknownTime = 1), result)
    val added = store.observeOfTrack(uuid(1)).first()
    assertEquals(listOf(10L, 20L), added.map { it.takenAt.epochSecond })
    assertEquals(listOf(uuid(2), uuid(2)), added.map { it.stopId })
  }

  @Test
  fun onlyUnknownTime_addsNothing() = runTest {
    val result = addPhotos(uuid(1), emptyList(), listOf("unknown"), null)

    assertEquals(AddPhotosResult(added = 0, unknownTime = 1), result)
  }
}
