package com.pathly.domain.weather

import com.pathly.domain.gateway.HourlyWeather
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong
import kotlin.uuid.Uuid

/** 天気を取る「いつ・どこ」。[hour] は着いた時刻の正時、座標は小数 2 桁（約 1km）に丸めた値（外に送るのもこの値）。 */
data class WeatherSpot(val hour: Instant, val latitude: Double, val longitude: Double) {
  companion object {
    fun of(arrival: Instant, latitude: Double, longitude: Double) = WeatherSpot(arrival.truncatedTo(ChronoUnit.HOURS), round(latitude), round(longitude))

    private fun round(degrees: Double): Double = (degrees * 100).roundToLong() / 100.0
  }
}

/** 立ち寄りに残した天気。[spot] が今の立ち寄りと違えば（時刻・場所を直した）、使わずに取り直す。 */
data class StopWeather(val stopId: Uuid, val spot: WeatherSpot, val weather: HourlyWeather)

/**
 * 立ち寄りの天気の置き場（→ adr/0086）。集約ではない（外から取った値の控えで、守る決まりもイベントも無い）。
 * 立ち寄りを消すと一緒に消える。
 */
interface StopWeatherStore {
  fun observeOfTrack(trackId: Uuid): Flow<List<StopWeather>>

  /** 立ち寄りの天気を入れる（あれば置き換える）。立ち寄りがもう無ければ何もしない。 */
  suspend fun save(weather: StopWeather)
}
