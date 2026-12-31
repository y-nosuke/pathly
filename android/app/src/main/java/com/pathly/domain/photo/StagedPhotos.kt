package com.pathly.domain.photo

import com.pathly.domain.track.Photo
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 足す写真の下書きを作った結果。[added] は縮小版を一時置き場に作ったもの、[alreadyAdded] は立ち寄りを指定して選んだ追加済みの写真、
 * [failed] は読めない・縮小版を置けないで足せなかった枚数。
 */
data class StagedPhotos(
  val added: List<Photo> = emptyList(),
  val alreadyAdded: List<Uuid> = emptyList(),
  val failed: Int = 0,
)

/** 足す写真。[uri] は端末のギャラリーの原本を読むための URI。 */
data class PhotoSource(
  val uri: String,
  val takenAt: Instant?,
  val stopId: Uuid? = null,
)
