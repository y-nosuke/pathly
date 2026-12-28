package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 経路の写真の情報（→ adr/0088）。画像は DB の外のファイル（名前は [id]）。経路を消すと行は一緒に消える。
 * [fileName] と [takenAt] は端末のギャラリーの原本を指す手掛かりで、同じ写真を二度足さないために一意にする。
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
  indices = [Index(value = ["trackId", "fileName", "takenAt"], unique = true)],
)
data class TrackPhotoEntity(
  @PrimaryKey
  val id: Uuid,
  val trackId: Uuid,
  val takenAt: Date,
  val fileName: String,
)
