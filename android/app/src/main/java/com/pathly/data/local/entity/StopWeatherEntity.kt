package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 立ち寄りの天気（→ adr/0086）。立ち寄りを消すと一緒に消える。
 * [hour]・[latitude]・[longitude] は取ったときの正時と座標（立ち寄りを直したら取り直すために持つ）。
 */
@Entity(
  tableName = "stop_weathers",
  foreignKeys = [
    ForeignKey(
      entity = StopEntity::class,
      parentColumns = ["id"],
      childColumns = ["stopId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
)
data class StopWeatherEntity(
  @PrimaryKey
  val stopId: Uuid,
  val hour: Date,
  val latitude: Double,
  val longitude: Double,
  /** `WeatherCondition` の名前。 */
  val condition: String,
  val celsius: Int,
  val precipitationMm: Double,
)
