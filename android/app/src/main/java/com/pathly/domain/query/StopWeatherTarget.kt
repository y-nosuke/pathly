package com.pathly.domain.query

import com.pathly.domain.weather.WeatherSpot
import java.time.Duration
import java.time.Instant
import kotlin.uuid.Uuid

/** 天気を添える立ち寄りと、その「いつ・どこ」。 */
data class StopWeatherTarget(val stopId: Uuid, val spot: WeatherSpot)

/**
 * 天気を添える立ち寄り: **すべての立ち寄り**（着いた順）。着いた時刻の 1 時間が終わっていないものは、まだ添えない
 * （→ docs/specs/tracks.md の「立ち寄りの天気」・adr/0087）。
 */
fun stopWeatherTargets(stops: List<StopView>, now: Instant): List<StopWeatherTarget> = stops
  .sortedBy { it.arrivalTime }
  .map { StopWeatherTarget(it.id, WeatherSpot.of(it.arrivalTime.toInstant(), it.place.latitude, it.place.longitude)) }
  .filter { it.spot.hour.plus(Duration.ofHours(1)) <= now }
