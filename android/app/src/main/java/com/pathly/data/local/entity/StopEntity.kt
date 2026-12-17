package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pathly.domain.shared.newUuid
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 立ち寄り（訪問）。places と gps_tracks を結ぶ関連。
 * 経路を消したら立ち寄りも消える（経路の中なので CASCADE）が、場所（places）は残す。
 * 場所（集約をまたぐ参照）は、確認を遅らせた NO ACTION（→ adr/0070）。場所をまとめると、立ち寄りを付け替えるポリシーが
 * 同じトランザクションで直し、DB はコミットのときに確かめるだけ。
 */
@Entity(
  tableName = "stops",
  foreignKeys = [
    ForeignKey(
      entity = GpsTrackEntity::class,
      parentColumns = ["id"],
      childColumns = ["trackId"],
      onDelete = ForeignKey.CASCADE,
    ),
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["placeId"],
      onDelete = ForeignKey.NO_ACTION,
      deferred = true,
    ),
  ],
  indices = [Index("placeId"), Index("trackId")],
)
data class StopEntity(
  @PrimaryKey
  val id: Uuid = newUuid(),
  val placeId: Uuid,
  val trackId: Uuid,
  val arrivalTime: Date,
  val departureTime: Date,
  /** その訪問のメモ（stop 単位。null/空=メモ無し）。場所名（place 単位）とは別物。 */
  val note: String? = null,
  val createdAt: Date = Date(),
)
