package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 経路の写真の情報（→ adr/0088）。画像は DB の外のファイル（名前は [id]）。経路を消すと行は一緒に消える。
 * [contentHash] は原本の中身のハッシュで、同じ写真を二度足さないために経路の中で一意にする。
 * [stopId] は本人が指定した立ち寄り。外部キーは張らない（立ち寄りを消しても値を残し、取り消しで戻ったら指定も戻るように。
 * 無い立ち寄りを指す間は、指定なしとして扱う）。
 * 原本を R2 に送ったかは、中身のハッシュで引く [OriginalEntity] が持つ。
 * [takenAt] が null（撮影日時が分からない）写真は、本人が置いた所を [area]（`PhotoArea` の名前。null は「撮影日時なし」の欄）と
 * [stopId] で、並びを [position] で持つ（→ adr/0092）。[beforePhotoId] はその前に置く撮影日時のある写真（null は区画の末尾。
 * ドラッグで並べ替えるまでは、いつも null）。
 * [latitude]・[longitude] は原本の Exif の撮った場所（無ければ両方 null）。地図に写真を出すのに使う。
 */
@Entity(
  tableName = "track_photos",
  foreignKeys = [
    ForeignKey(
      entity = GpsTrackEntity::class,
      parentColumns = ["id"],
      childColumns = ["trackId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["trackId", "contentHash"], unique = true), Index("stopId")],
)
data class TrackPhotoEntity(
  @PrimaryKey
  val id: Uuid,
  val trackId: Uuid,
  val stopId: Uuid?,
  val takenAt: Date?,
  val contentHash: String,
  val area: String? = null,
  val beforePhotoId: Uuid? = null,
  val position: Int = 0,
  val latitude: Double? = null,
  val longitude: Double? = null,
)
