package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.FakePhotoStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** 写真選択ツールで選んだものを、追加の一覧に並べる。→ docs/specs/photos.md の「追加する」 */
class PickPhotosUseCaseTest {

  private val at = Instant.ofEpochSecond(20)
  private val gallery = object : PhotoGallery {
    override fun access() = PhotoAccess.NONE
    override suspend fun takenBetween(from: Instant, to: Instant) = emptyList<GalleryPhoto>()
    override suspend fun takenAt(uri: String): Instant? = if (uri == "unknown") null else at
  }

  // 偽物の置き場は、# より前が同じ URI を同じ中身とみなす。
  private val pickPhotos = PickPhotosUseCase(gallery, FakePhotoStore())

  @Test
  fun newPhotosAreListedAndChecked_includingUnknownTime() = runTest {
    val result = pickPhotos(listOf("a", "b", "unknown"), emptyList())

    assertEquals(PickPhotosResult(listOf(GalleryPhoto("a", at), GalleryPhoto("b", at), GalleryPhoto("unknown", null)), listOf("a", "b", "unknown")), result)
  }

  @Test
  fun unknownTime_sameImageAsListed_isNotListedTwice() = runTest {
    val result = pickPhotos(listOf("unknown"), listOf(GalleryPhoto("unknown", null)))

    assertEquals(PickPhotosResult(checked = listOf("unknown")), result)
  }

  @Test
  fun candidateAppearingAfterPick_isReportedAsDuplicate() = runTest {
    val candidates = listOf(GalleryPhoto("a", at), GalleryPhoto("b", at))

    assertEquals(setOf("a"), pickPhotos.duplicates(candidates, listOf(GalleryPhoto("a#picker", at))))
  }

  @Test
  fun sameImageWithOffsetGap_isStillTheSame() = runTest {
    val result = pickPhotos(listOf("a#picker"), listOf(GalleryPhoto("a", at.plusSeconds(9 * 3600))))

    assertEquals(PickPhotosResult(checked = listOf("a")), result)
  }

  @Test
  fun sameImageAsShown_checksTheShownOne_insteadOfListingTwice() = runTest {
    val result = pickPhotos(listOf("a#picker"), listOf(GalleryPhoto("a", at)))

    assertEquals(PickPhotosResult(checked = listOf("a")), result)
  }
}
