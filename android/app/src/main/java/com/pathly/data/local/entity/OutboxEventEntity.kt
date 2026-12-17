package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import kotlin.uuid.Uuid

/**
 * アウトボックスの 1 行（後で処理するイベント → adr/0074・docs/designs/domain-model.md の「後で処理するイベント」）。
 * Unit of Work がコミットと同じトランザクションで書き、`OutboxWorker` が古い順に処理して消す。
 *
 * - 「もう引いたか」の正はここではなく場所の側（名前: `place_resolutions` の行・地域: `places.regionResolvedAt`）。この表は「やる仕事の列」だけ。
 * - 同じ場所に同じ仕事は 1 行（`type`・`placeId` の一意の索引。何度積まれても解決は 1 回）。
 * - 場所が消えたら仕事も要らないので **CASCADE**（集約ではないので、集約をまたぐ外部キーの決まり → adr/0070 には当てはめない）。
 */
@Entity(
  tableName = "outbox_events",
  foreignKeys = [
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["placeId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["type", "placeId"], unique = true), Index("placeId")],
)
data class OutboxEventEntity(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  /** 仕事の種類（[TYPE_RESOLVE_PLACE_NAME]・[TYPE_RESOLVE_PLACE_REGION]）。 */
  val type: String,
  val placeId: Uuid,
  val createdAt: Date,
) {
  companion object {
    /** 場所の名前を Places で引く。 */
    const val TYPE_RESOLVE_PLACE_NAME = "RESOLVE_PLACE_NAME"

    /** 場所の地域を Geocoder で引く。 */
    const val TYPE_RESOLVE_PLACE_REGION = "RESOLVE_PLACE_REGION"
  }
}
