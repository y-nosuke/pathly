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
  /** 原本の中身の SHA-256。同じ写真を二重に足さないために使う。 */
  val contentHash: String,
  /** 原本を R2 に送ったか。下書き（保存前）の写真は [OriginalState.NONE]。 */
  val original: OriginalState = OriginalState.NONE,
)

/** 写真の原本の行き先（→ docs/specs/photos.md の「送る」）。 */
enum class OriginalState {
  /** 原本の写しを持っていない（原本を送る前の版で足した・写せなかった）。 */
  NONE,

  /** 原本の写しをアプリの中に置いて、送るのを待っている。 */
  PENDING,
  SENT,
}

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
  val takenAt: Instant,
  val stopId: Uuid? = null,
)
