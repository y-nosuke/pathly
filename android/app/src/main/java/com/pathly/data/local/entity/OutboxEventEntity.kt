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
 * - 仕事の相手は、場所（[placeId]）か写真の原本（[contentHash]）のどちらか一方。
 * - 同じ相手に同じ仕事は 1 行（`type` と相手の一意の索引。何度積まれても 1 回）。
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
  indices = [Index(value = ["type", "placeId"], unique = true), Index(value = ["type", "contentHash"], unique = true), Index("placeId")],
)
data class OutboxEventEntity(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  /** 仕事の種類（[TYPE_RESOLVE_PLACE_NAME]・[TYPE_RESOLVE_PLACE_REGION]・[TYPE_SYNC_ORIGINAL]）。 */
  val type: String,
  val placeId: Uuid?,
  val createdAt: Date,
  val contentHash: String? = null,
) {
  companion object {
    /** 場所の名前を Places で引く。 */
    const val TYPE_RESOLVE_PLACE_NAME = "RESOLVE_PLACE_NAME"

    /** 場所の地域を Geocoder で引く。 */
    const val TYPE_RESOLVE_PLACE_REGION = "RESOLVE_PLACE_REGION"

    /** 写真の原本を、使う写真があるかに合わせて R2 に置く・ごみ箱に移す。 */
    const val TYPE_SYNC_ORIGINAL = "SYNC_ORIGINAL"
  }
}
