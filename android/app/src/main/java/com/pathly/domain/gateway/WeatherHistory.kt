package com.pathly.domain.gateway

import java.time.Instant

/** ある地点の、ある 1 時間の天気。[precipitationMm] はその 1 時間の降水量。 */
data class HourlyWeather(
  val condition: WeatherCondition,
  val celsius: Int,
  val precipitationMm: Double,
)

/**
 * 過ぎた時刻の天気を、外部の天気サービスに問い合わせる。オフライン・失敗時は null。
 * **Unit of Work の中では呼ばない**（ロックを持ったまま通信しない → adr/0067）。
 */
interface WeatherHistory {
  /** [hour]（正時）から 1 時間の、[latitude]・[longitude] の天気。 */
  suspend fun at(latitude: Double, longitude: Double, hour: Instant): HourlyWeather?
}
