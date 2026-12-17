package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pathly.domain.shared.newUuid
import kotlin.uuid.Uuid

/**
 * 計画の行（→ adr/0050）。[placeId] があれば場所の行、null なら予定の行（内容は [title]）。
 *
 * - [dayIndex] は 1〜計画の日数、[position] は日の中の順番（0 から）。
 * - [plannedTime] は着く時刻（0 時からの分）、[stayMinutes] は滞在の目安（分）。どちらも任意。
 * - 計画を消すと行も消える（計画の中なので CASCADE）。
 * - 場所（集約をまたぐ参照）は、確認を遅らせた NO ACTION（→ adr/0070）。場所をまとめる・消すと、計画の行を付け替える・消すポリシーが
 *   同じトランザクションで直し、DB はコミットのときに確かめるだけ。
 */
@Entity(
  tableName = "plan_items",
  foreignKeys = [
    ForeignKey(
      entity = PlanEntity::class,
      parentColumns = ["id"],
      childColumns = ["planId"],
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
  indices = [Index(value = ["planId"]), Index(value = ["placeId"])],
)
data class PlanItemEntity(
  @PrimaryKey
  val id: Uuid = newUuid(),
  val planId: Uuid,
  val dayIndex: Int,
  val position: Int,
  val placeId: Uuid? = null,
  val title: String? = null,
  val note: String? = null,
  val plannedTime: Int? = null,
  val stayMinutes: Int? = null,
)
