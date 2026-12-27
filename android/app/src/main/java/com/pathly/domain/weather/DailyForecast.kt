package com.pathly.domain.weather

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

/** ある地点の 1 日の天気予報。気温は摂氏の整数。降水確率は取れないことがある。 */
data class DailyForecast(
  val date: LocalDate,
  val condition: WeatherCondition,
  val maxCelsius: Int,
  val minCelsius: Int,
  val precipitationPercent: Int?,
)
