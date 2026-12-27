package com.pathly.data.repository

import com.pathly.data.local.dao.StopWeatherDao
import com.pathly.data.local.entity.StopWeatherEntity
import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.domain.weather.StopWeather
import com.pathly.domain.weather.StopWeatherStore
import com.pathly.domain.weather.WeatherSpot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [StopWeatherStore] の実装（Room の `stop_weathers`）。 */
@Singleton
class RoomStopWeatherStore @Inject constructor(
  private val dao: StopWeatherDao,
) : StopWeatherStore {

  // 知らない区分の行（新しい版が書いたものなど）は無いものとして扱う（取り直して上書きする）。
  override fun observeOfTrack(trackId: Uuid): Flow<List<StopWeather>> = dao.observeByTrack(trackId).map { rows -> rows.mapNotNull { it.toDomain() } }

  override suspend fun save(weather: StopWeather) {
    val spot = weather.spot
    val value = weather.weather
    dao.upsert(weather.stopId, Date.from(spot.hour), spot.latitude, spot.longitude, value.condition.name, value.celsius, value.precipitationMm)
  }

  private fun StopWeatherEntity.toDomain(): StopWeather? {
    val known = WeatherCondition.entries.firstOrNull { it.name == condition } ?: return null
    return StopWeather(stopId, WeatherSpot(hour.toInstant(), latitude, longitude), HourlyWeather(known, celsius, precipitationMm))
  }
}
