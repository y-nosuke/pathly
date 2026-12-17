package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pathly.domain.shared.newUuid
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 計画の版（→ adr/0054。v24）。「保存」のたびと、場所を手で消した・まとめたときに、計画の中身を丸ごと残す。
 *
 * - [reason] は null＝保存 / `PlanVersionReason` の名前（理由付きの自動の版）。
 * - [json] は名前・メモ・開始日・日数・行（場所は id と、その時の名前・座標 → `PlanVersionCodec`）。
 * - 計画を消すと消える（CASCADE）。
 */
@Entity(
  tableName = "plan_versions",
  foreignKeys = [
    ForeignKey(
      entity = PlanEntity::class,
      parentColumns = ["id"],
      childColumns = ["planId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["planId"])],
)
data class PlanVersionEntity(
  @PrimaryKey
  val id: Uuid = newUuid(),
  val planId: Uuid,
  val createdAt: Date,
  val reason: String? = null,
  val json: String,
)

/**
 * 計画の状態の変化（→ adr/0054。v24）。手で付けた完了・中止・取り消しと、自動の変化。
 *
 * - [status] は変わった後の状態（`PlanStatus` の名前）、[reason] は `PlanStatusReason` の名前。
 * - [changedAt] は気付いた時刻ではなく実際に変わった時刻（最後の日が過ぎた完了は最後の日の翌日 0:00）。
 * - [versionId] は保存で状態も変わったときだけ、その保存でできた版（版が消えれば null）。
 * - 計画を消すと消える（CASCADE）。
 */
@Entity(
  tableName = "plan_status_changes",
  foreignKeys = [
    ForeignKey(
      entity = PlanEntity::class,
      parentColumns = ["id"],
      childColumns = ["planId"],
      onDelete = ForeignKey.CASCADE,
    ),
    ForeignKey(
      entity = PlanVersionEntity::class,
      parentColumns = ["id"],
      childColumns = ["versionId"],
      onDelete = ForeignKey.SET_NULL,
    ),
  ],
  indices = [Index(value = ["planId"]), Index(value = ["versionId"])],
)
data class PlanStatusChangeEntity(
  @PrimaryKey
  val id: Uuid = newUuid(),
  val planId: Uuid,
  val changedAt: Date,
  val status: String,
  val reason: String,
  val versionId: Uuid? = null,
)
