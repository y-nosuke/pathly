package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.Photo
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.photo.StagedPhotos
import javax.inject.Inject
import kotlin.uuid.Uuid

/** 写真を追加する下書き。[unknownTime] は撮影日時が分からず追加しない枚数（ほかは [StagedPhotos] と同じ）。 */
data class AddPhotosResult(
  val added: List<Photo> = emptyList(),
  val alreadyAdded: List<Uuid> = emptyList(),
  val unknownTime: Int = 0,
  val failed: Int = 0,
)

/** 選んだ写真を経路に追加する下書きを作る（→ docs/specs/photos.md の「追加する」）。経路に入るのは［保存］を押したとき。 */
class AddPhotosUseCase @Inject constructor(
  private val gallery: PhotoGallery,
  private val photos: PhotoStore,
) {
  /**
   * [candidates]（撮影日時の分かっている候補）と [pickedUris]（写真選択ツールで選んだもの）の縮小版を作る。
   * [stopId] は立ち寄りの行から追加したときの指定。[current] は下書きを当てた経路の写真。
   */
  suspend operator fun invoke(
    trackId: Uuid,
    candidates: List<GalleryPhoto>,
    pickedUris: List<String>,
    stopId: Uuid?,
    current: List<Photo>,
  ): AddPhotosResult {
    val picked = pickedUris.map { it to gallery.takenAt(it) }
    val sources = candidates.map { PhotoSource(it.uri, it.takenAt, stopId) } +
      picked.mapNotNull { (uri, takenAt) -> takenAt?.let { PhotoSource(uri, it, stopId) } }
    val staged = if (sources.isEmpty()) StagedPhotos() else photos.stage(trackId, sources, current)
    return AddPhotosResult(staged.added, staged.alreadyAdded, unknownTime = picked.count { it.second == null }, failed = staged.failed)
  }
}
