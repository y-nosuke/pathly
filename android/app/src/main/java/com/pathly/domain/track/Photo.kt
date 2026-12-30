package com.pathly.domain.track

import com.pathly.domain.shared.StopId
import java.time.Instant
import kotlin.uuid.Uuid

/** 経路の写真 1 枚の情報（`track_photos` の 1 行 → docs/specs/photos.md）。経路の集約の中のエンティティ。画像は集約の外のファイル。 */
data class Photo(
  val id: Uuid,
  val trackId: Uuid,
  /** 本人が指定した立ち寄り。null か、経路に無い立ち寄りなら、撮影時刻で並べる（立ち寄りを消しても値は残し、戻せば指定も戻る）。 */
  val stopId: Uuid?,
  val takenAt: Instant,
  /** 原本の中身の SHA-256。同じ写真を経路に二重に足さないために使う。 */
  val contentHash: String,
  /** 原本を R2 に送ったか。画面の読み出しだけが埋める（集約は読みも書きもしない）。下書きの写真は [OriginalState.NONE]。 */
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
