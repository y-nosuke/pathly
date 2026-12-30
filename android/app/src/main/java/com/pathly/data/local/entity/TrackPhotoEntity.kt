package com.pathly.data.local.entity

import androidx.room.ColumnInfo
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
 * [originalState] は原本を R2 に送ったか（domain の OriginalState の名前）。
 * [originalKey] は送った先の名前（版ごとの接頭辞より後ろ）。送るまでは null。後で取る・移すときに、計算し直さず使う。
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
  val takenAt: Date,
  val contentHash: String,
  @ColumnInfo(defaultValue = "NONE")
  val originalState: String = "NONE",
  val originalKey: String? = null,
)
