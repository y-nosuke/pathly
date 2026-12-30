package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.photo.StagedPhotos
import com.pathly.domain.track.Photo
import javax.inject.Inject
import kotlin.uuid.Uuid

/** 写真を追加する下書き（中身は [StagedPhotos] と同じ）。 */
data class AddPhotosResult(
  val added: List<Photo> = emptyList(),
  val alreadyAdded: List<Uuid> = emptyList(),
  val failed: Int = 0,
)

/** 選んだ写真を経路に追加する下書きを作る（→ docs/specs/photos.md の「追加する」）。経路に入るのは［保存］を押したとき。 */
class AddPhotosUseCase @Inject constructor(
  private val photos: PhotoStore,
) {
  /**
   * [selected]（追加の一覧でチェックした写真）の縮小版を作る。
   * [stopId] は立ち寄りの行から追加したときの指定。[current] は下書きを当てた経路の写真。
   */
  suspend operator fun invoke(
    trackId: Uuid,
    selected: List<GalleryPhoto>,
    stopId: Uuid?,
    current: List<Photo>,
  ): AddPhotosResult {
    val sources = selected.map { PhotoSource(it.uri, it.takenAt, stopId) }
    val staged = if (sources.isEmpty()) StagedPhotos() else photos.stage(trackId, sources, current)
    return AddPhotosResult(staged.added, staged.alreadyAdded, staged.failed)
  }
}
