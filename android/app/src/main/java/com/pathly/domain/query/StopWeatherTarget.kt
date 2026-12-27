package com.pathly.domain.query

import com.pathly.domain.shared.Geo
import com.pathly.domain.weather.WeatherSpot
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.uuid.Uuid

/** 天気を添える立ち寄りと、その「いつ・どこ」。 */
data class StopWeatherTarget(val stopId: Uuid, val spot: WeatherSpot)

/**
 * 天気を添える立ち寄り: 日ごと（着いた日。[zone] の日付）の**最初の立ち寄り**と、直前に天気を添えた所から
 * [WEATHER_AGAIN_METERS] 以上離れた立ち寄り。着いた時刻の 1 時間が終わっていないものは、まだ添えない
 * （→ docs/specs/tracks.md の「立ち寄りの天気」）。
 */
fun stopWeatherTargets(stops: List<StopView>, now: Instant, zone: ZoneId): List<StopWeatherTarget> = stops
  .sortedBy { it.arrivalTime }
  .groupBy { it.arrivalTime.toInstant().atZone(zone).toLocalDate() }
  .values
  .flatMap { ofDay ->
    val shown = mutableListOf<StopView>()
    ofDay.forEach { stop ->
      val previous = shown.lastOrNull()
      if (previous == null ||
        Geo.distanceMeters(previous.place.latitude, previous.place.longitude, stop.place.latitude, stop.place.longitude) >= WEATHER_AGAIN_METERS
      ) {
        shown += stop
      }
    }
    shown
  }
  .map { StopWeatherTarget(it.id, WeatherSpot.of(it.arrivalTime.toInstant(), it.place.latitude, it.place.longitude)) }
  .filter { it.spot.hour.plus(Duration.ofHours(1)) <= now }
