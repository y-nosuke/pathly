package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 記録中の集約（`com.pathly.domain.recording.Recording`）の 1 行。記録中の経路 1 本に 1 行あり、記録を終えたら消す（→ adr/0072）。
 *
 * 検出の到達点・検出の立ち寄り中・手で始めた立ち寄り中を持つ。GPS の点・補正の点・確定した立ち寄りは持たない（それぞれの表にある）。
 * 外部キーはどれも集約をまたぐので、確認を遅らせた NO ACTION（→ adr/0070）。経路を消す・場所をまとめると、ポリシーが同じトランザクションで直す。
 */
@Entity(
  tableName = "recordings",
  foreignKeys = [
    ForeignKey(
      entity = GpsTrackEntity::class,
      parentColumns = ["id"],
      childColumns = ["trackId"],
      onDelete = ForeignKey.NO_ACTION,
      deferred = true,
    ),
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["detectedPlaceId"],
      onDelete = ForeignKey.NO_ACTION,
      deferred = true,
    ),
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["manualPlaceId"],
      onDelete = ForeignKey.NO_ACTION,
      deferred = true,
    ),
  ],
  indices = [Index("detectedPlaceId"), Index("manualPlaceId")],
)
data class RecordingEntity(
  @PrimaryKey
  val trackId: Uuid,
  /** 検出の到達点（確定した立ち寄りの最後の出発）。これより後の補正の点だけを検出にかける。null はまだ無い。 */
  val detectionBoundary: Date?,
  // ---- 検出の立ち寄り中（到着が null なら無い） ----
  val detectedArrival: Date?,
  val detectedDeparture: Date?,
  val detectedLatitude: Double?,
  val detectedLongitude: Double?,
  /** その滞在のために確保した場所（まだなら null）。 */
  val detectedPlaceId: Uuid?,
  /** 立ち寄り中として見せるか（今の位置が滞在の半径の中）。 */
  val detectedVisible: Boolean,
  // ---- 手で始めた立ち寄り中（場所が null なら無い） ----
  val manualPlaceId: Uuid?,
  val manualArrival: Date?,
  val manualAnchorLatitude: Double?,
  val manualAnchorLongitude: Double?,
  val manualLastInside: Date?,
  val manualCreatedPlace: Boolean,
  val manualOutsideSince: Date?,
  val manualNote: String?,
  val manualDismissed: Boolean,
)
