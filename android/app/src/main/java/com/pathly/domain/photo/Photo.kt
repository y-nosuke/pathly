package com.pathly.domain.photo

import java.time.Instant
import kotlin.uuid.Uuid

/** 経路の写真 1 枚の情報（→ docs/specs/photos.md）。画像は [PhotoStore.imagePath] で引く。 */
data class Photo(
  val id: Uuid,
  val trackId: Uuid,
  /** 本人が指定した立ち寄り。null か、経路に無い立ち寄りなら、撮影時刻で並べる。 */
  val stopId: Uuid?,
  val takenAt: Instant,
)

/** 写真を足した結果の枚数。[failed] は読めない・縮小版を置けないで足せなかったもの（追加済みはどちらにも数えない）。 */
data class PhotoAddCount(
  val added: Int,
  val failed: Int = 0,
)

/** 足す写真。[uri] は端末のギャラリーの原本を読むための URI。 */
data class PhotoSource(
  val uri: String,
  val takenAt: Instant,
  val stopId: Uuid? = null,
)
