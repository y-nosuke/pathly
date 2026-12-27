package com.pathly.domain.gateway

import com.pathly.domain.gateway.DailyForecast

/**
 * 地点の日ごとの天気予報を、外部の天気サービスに問い合わせる。オフライン・失敗時は空。
 * **Unit of Work の中では呼ばない**（ロックを持ったまま通信しない → adr/0067）。
 */
interface WeatherForecasts {
  /** [latitude]・[longitude] の、今日から予報のある日までの天気。 */
  suspend fun daily(latitude: Double, longitude: Double): List<DailyForecast>
}
