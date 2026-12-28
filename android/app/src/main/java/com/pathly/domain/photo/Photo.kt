package com.pathly.domain.photo

import java.time.Instant
import kotlin.uuid.Uuid

/** 経路の写真 1 枚の情報（→ docs/specs/photos.md）。画像は [PhotoStore.imagePath] で引く。 */
data class Photo(
  val id: Uuid,
  val trackId: Uuid,
  val takenAt: Instant,
  /** 端末のギャラリーの原本のファイル名。撮影時刻と合わせて、原本を指す手掛かりにする。 */
  val fileName: String,
)

/** 足す写真。[uri] は端末のギャラリーの原本を読むための URI。 */
data class PhotoSource(
  val uri: String,
  val takenAt: Instant,
  val fileName: String,
)
