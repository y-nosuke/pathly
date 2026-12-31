package com.pathly.domain.gateway

import java.time.Instant

/** 端末の写真をどこまで読めるか。 */
enum class PhotoAccess {
  ALL,

  /** 「選んだ写真だけ」を許可した。 */
  SELECTED,
  NONE,
}

/** 端末のギャラリーの写真 1 枚。[takenAt] は撮影日時（分からなければ null。候補はいつも持つ）。 */
data class GalleryPhoto(
  val uri: String,
  val takenAt: Instant?,
)

/** 端末のギャラリーを読む窓口（読むだけ → docs/specs/photos.md）。 */
interface PhotoGallery {

  fun access(): PhotoAccess

  /** カメラの保存先の写真のうち、撮影日時が [from] から [to] までのもの（撮影日時の順）。読めなければ空。 */
  suspend fun takenBetween(from: Instant, to: Instant): List<GalleryPhoto>

  /** [uri] の写真の撮影日時。分からなければ null。 */
  suspend fun takenAt(uri: String): Instant?
}
