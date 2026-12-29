package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.PhotoAddCount
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.PhotoStore
import javax.inject.Inject
import kotlin.uuid.Uuid

/** 写真を追加した結果。[unknownTime] は撮影日時が分からず追加しなかった枚数、[failed] は読めないなどで失敗した枚数。 */
data class AddPhotosResult(
  val added: Int,
  val unknownTime: Int,
  val failed: Int = 0,
)

/** 選んだ写真を経路に追加する（→ docs/specs/photos.md の「追加する」）。 */
class AddPhotosUseCase @Inject constructor(
  private val gallery: PhotoGallery,
  private val photos: PhotoStore,
) {
  /**
   * [candidates]（撮影日時の分かっている候補）と [pickedUris]（写真選択ツールで選んだもの）を追加する。
   * [stopId] は立ち寄りの行から追加したときの指定。
   */
  suspend operator fun invoke(
    trackId: Uuid,
    candidates: List<GalleryPhoto>,
    pickedUris: List<String>,
    stopId: Uuid?,
  ): AddPhotosResult {
    val picked = pickedUris.map { it to gallery.takenAt(it) }
    val sources = candidates.map { PhotoSource(it.uri, it.takenAt, stopId) } +
      picked.mapNotNull { (uri, takenAt) -> takenAt?.let { PhotoSource(uri, it, stopId) } }
    val count = if (sources.isEmpty()) PhotoAddCount(0) else photos.add(trackId, sources)
    return AddPhotosResult(added = count.added, unknownTime = picked.count { it.second == null }, failed = count.failed)
  }
}
