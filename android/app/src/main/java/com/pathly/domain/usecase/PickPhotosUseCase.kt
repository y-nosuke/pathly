package com.pathly.domain.usecase

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.PhotoStore
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

/**
 * 写真選択ツールで選んだものを、追加の一覧に並べた結果。[photos] は一覧に無かった写真、[checked] はチェックを付ける写真の URI、
 * [unknownTime] は撮影日時が分からず追加できない枚数。
 */
data class PickPhotosResult(
  val photos: List<GalleryPhoto> = emptyList(),
  val checked: List<String> = emptyList(),
  val unknownTime: Int = 0,
)

/** 写真選択ツールで選んだものを、追加の一覧に並べる（→ docs/specs/photos.md の「追加する」）。 */
class PickPhotosUseCase @Inject constructor(
  private val gallery: PhotoGallery,
  private val store: PhotoStore,
) {
  /** [shown] は一覧に出ている写真。同じ写真は 2 枚並べず、出ているほうにチェックを付ける。 */
  suspend operator fun invoke(uris: List<String>, shown: List<GalleryPhoto>): PickPhotosResult {
    val added = mutableListOf<GalleryPhoto>()
    val checked = mutableListOf<String>()
    var unknownTime = 0
    for (uri in uris) {
      val takenAt = gallery.takenAt(uri)
      if (takenAt == null) {
        unknownTime++
        continue
      }
      val same = find(uri, takenAt, shown + added)
      if (same == null) added += GalleryPhoto(uri, takenAt)
      checked += same?.uri ?: uri
    }
    return PickPhotosResult(added, checked.distinct(), unknownTime)
  }

  /** [candidates] のうち、選んで一覧に並べた [picked] と同じ写真の URI（許可した後に、候補にも出てきたもの）。 */
  suspend fun duplicates(candidates: List<GalleryPhoto>, picked: List<GalleryPhoto>): Set<String> = candidates
    .filter { find(it.uri, it.takenAt, picked) != null }
    .mapTo(HashSet()) { it.uri }

  /** 選択ツールの URI はギャラリーの URI と違うので、撮影日時が同じものは中身で比べる（時差の分のずれは同じとみなす）。 */
  private suspend fun find(uri: String, takenAt: Instant, photos: List<GalleryPhoto>): GalleryPhoto? {
    photos.firstOrNull { it.uri == uri }?.let { return it }
    val sameTime = photos.filter { differsOnlyByOffset(it.takenAt, takenAt) }
    if (sameTime.isEmpty()) return null
    val hash = store.contentHash(uri) ?: return null
    return sameTime.firstOrNull { store.contentHash(it.uri) == hash }
  }

  // 時差の書かれていない写真は、ギャラリーが推し量った時差と端末の時間帯がずれることがある。時差は 15 分の倍数。
  private fun differsOnlyByOffset(a: Instant, b: Instant): Boolean {
    val millis = Duration.between(a, b).abs().toMillis()
    return millis <= MAX_OFFSET_GAP.toMillis() && millis % OFFSET_STEP.toMillis() == 0L
  }

  private companion object {
    val OFFSET_STEP: Duration = Duration.ofMinutes(15)
    val MAX_OFFSET_GAP: Duration = Duration.ofHours(26)
  }
}
