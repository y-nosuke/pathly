package com.pathly.domain.track

import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.StopId
import java.time.Instant
import kotlin.uuid.Uuid

/** 経路の写真 1 枚の情報（`track_photos` の 1 行 → docs/specs/photos.md）。経路の集約の中のエンティティ。画像は集約の外のファイル。 */
data class Photo(
  val id: Uuid,
  val trackId: Uuid,
  /** 本人が指定した立ち寄り。null か、経路に無い立ち寄りなら、撮影時刻で並べる（立ち寄りを消しても値は残し、戻せば指定も戻る）。 */
  val stopId: Uuid?,
  /** 撮影日時。分からない写真は null（本来ない時刻は作らない → docs/adr/0092）。 */
  val takenAt: Instant?,
  /** 原本の中身の SHA-256。同じ写真を経路に二重に足さないために使う。 */
  val contentHash: String,
  /** 原本を R2 に送ったか。画面の読み出しだけが埋める（集約は読みも書きもしない）。下書きの写真は [OriginalState.NONE]。 */
  val original: OriginalState = OriginalState.NONE,
  /** 撮影日時のない写真を本人が置いた区画。null は「撮影日時なし」の欄。撮影日時のある写真は時刻で並ぶので、いつも null。 */
  val area: PhotoArea? = null,
  /** 撮影日時のない写真どうしの順番（小さいほうが先）。 */
  val position: Int = 0,
  /** 撮影日時のない写真を、どの撮影日時のある写真の前に並べるか。null か、同じ区画に無ければ、区画の末尾。 */
  val beforePhotoId: Uuid? = null,
  /** 原本に書かれていた撮った場所。無い（付けずに撮った・取り除かれていた・許可が無かった）写真は null。 */
  val location: Coordinate? = null,
) {
  /** 撮影日時のない写真を置いた所。 */
  val place: PhotoPlace? get() = area?.let { PhotoPlace(it, stopId) }
}

/** 撮影日時のない写真を置ける区画（`track_photos.area`）。 */
enum class PhotoArea {
  BEFORE_START,

  /** 最初の立ち寄りの前の移動中（立ち寄りの無い経路では、記録の時間内）。 */
  BEFORE_STOPS,

  /** 立ち寄りの行の下。 */
  AT_STOP,

  /** 立ち寄りの後の移動中。 */
  AFTER_STOP,
  AFTER_END,
}

/** 区画 1 つ。[stopId] は [PhotoArea.AT_STOP]・[PhotoArea.AFTER_STOP] の立ち寄り（ほかは null）。 */
data class PhotoPlace(val area: PhotoArea, val stopId: Uuid? = null)

/** 写真の原本の行き先（→ docs/specs/photos.md の「送る」）。 */
enum class OriginalState {
  /** 原本の写しを持っていない（原本を送る前の版で足した・写せなかった）。 */
  NONE,

  /** 原本の写しをアプリの中に置いて、送るのを待っている。 */
  PENDING,
  SENT,
}
