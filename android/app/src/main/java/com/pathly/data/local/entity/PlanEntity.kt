package com.pathly.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.Date

/**
 * 計画（→ adr/0050）。行（[PlanItemEntity]）を日ごとに並べる入れ物。
 *
 * - [startDate] は開始日（エポック日＝1970-01-01 からの日数。時刻なし）。null は「日付なし」。
 * - [dayCount] は 1 以上（1 は日帰り）。開始日が無くても持つ。
 * - [status] は状態（`PlanStatus` の名前）。[statusSetManually] は手で付けた完了・中止か、[statusChangedAt] は実際に変わった時刻
 *   （→ adr/0054。v24）。保存では変えず、`PlanHistory` が状態を求め直して書く。
 * - [completionPromptOff] は「完了にしますか？」を聞くのをやめた（ダイアログで「もう聞かない」を選んだ）か（v25・#310）。保存では変えない。
 */
@Entity(tableName = "plans")
data class PlanEntity(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  val title: String,
  val note: String? = null,
  val startDate: Long? = null,
  val dayCount: Int = 1,
  val createdAt: Date = Date(),
  val updatedAt: Date = Date(),
  @ColumnInfo(defaultValue = "'PLANNING'")
  val status: String = "PLANNING",
  @ColumnInfo(defaultValue = "0")
  val statusSetManually: Boolean = false,
  @ColumnInfo(defaultValue = "0")
  val statusChangedAt: Date = Date(),
  @ColumnInfo(defaultValue = "0")
  val completionPromptOff: Boolean = false,
)
