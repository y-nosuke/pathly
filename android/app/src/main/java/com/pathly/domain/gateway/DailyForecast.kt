package com.pathly.domain.gateway

import java.time.LocalDate

/** 天気の区分（アイコン 1 つに対応する）。[label] は読み上げに使う。 */
enum class WeatherCondition(val label: String) {
  CLEAR("晴れ"),
  PARTLY_CLOUDY("晴れ時々曇り"),
  CLOUDY("曇り"),
  FOG("霧"),
  RAIN("雨"),
  SNOW("雪"),
  THUNDER("雷"),
}

/** ある地点の、[hour] 時（現地の 0〜23 時）の予報。[precipitationPercent] はその時からの 1 時間の降水確率。 */
data class HourForecast(
  val hour: Int,
  val condition: WeatherCondition,
  val celsius: Int,
  val precipitationPercent: Int?,
)

/** ある地点の 1 日の天気予報。気温は摂氏の整数。降水確率は取れないことがある。[hours] は値のそろう時刻だけ。 */
data class DailyForecast(
  val date: LocalDate,
  val condition: WeatherCondition,
  val maxCelsius: Int,
  val minCelsius: Int,
  val precipitationPercent: Int?,
  val hours: List<HourForecast> = emptyList(),
) {
  /** 0 時からの分 [minutes] を含む 1 時間の予報（分は切り捨て。立ち寄りの天気と同じ）。無ければ null。 */
  fun at(minutes: Int): HourForecast? = hours.firstOrNull { it.hour == minutes / 60 }
}
