package com.pathly.presentation.history

import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.domain.gateway.WeatherHistory
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopView
import com.pathly.domain.weather.StopWeather
import com.pathly.domain.weather.StopWeatherStore
import com.pathly.domain.weather.WeatherSpot
import com.pathly.testing.uuid
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import kotlin.uuid.Uuid

/** 経路詳細の立ち寄りの天気の出し方と残し方。→ docs/specs/tracks.md の「立ち寄りの天気」 */
@OptIn(ExperimentalCoroutinesApi::class)
class TrackStopWeatherTest {

  private val sunny = HourlyWeather(WeatherCondition.CLEAR, 8, 0.0)
  private val rainy = HourlyWeather(WeatherCondition.RAIN, 6, 2.0)

  private var answer: HourlyWeather? = sunny
  private val asked = mutableListOf<Instant>()
  private val history = object : WeatherHistory {
    override suspend fun at(latitude: Double, longitude: Double, hour: Instant): HourlyWeather? {
      asked += hour
      return answer
    }
  }

  private val kept = MutableStateFlow<List<StopWeather>>(emptyList())
  private val store = object : StopWeatherStore {
    override fun observeOfTrack(trackId: Uuid): Flow<List<StopWeather>> = kept

    override suspend fun save(weather: StopWeather) {
      kept.value = kept.value.filterNot { it.stopId == weather.stopId } + weather
    }
  }

  private val shown = MutableStateFlow<List<StopView>>(emptyList())
  private val saved = MutableStateFlow<List<StopView>>(emptyList())

  private fun stop(arrival: String) = StopView(
    id = uuid(1),
    place = PlaceView(uuid(2), null, 35.0, 139.0, null, null, null, null, null, Date(0), Date(0)),
    trackId = uuid(3),
    arrivalTime = Date.from(Instant.parse(arrival)),
    departureTime = Date.from(Instant.parse(arrival)),
  )

  private val morning = stop("2026-12-20T01:10:00Z")
  private val noon = stop("2026-12-20T03:10:00Z")
  private fun spot(hour: String) = WeatherSpot(Instant.parse(hour), 35.0, 139.0)

  private fun TestScope.subject(): TrackStopWeather = TrackStopWeather(
    MutableStateFlow(uuid(3)),
    shown,
    saved,
    history,
    store,
    backgroundScope,
    now = { Instant.parse("2026-12-31T00:00:00Z") },
    zone = { ZoneOffset.UTC },
  ).also {
    it.byStop.launchIn(backgroundScope)
    runCurrent()
  }

  private fun TrackStopWeather.state(): StopWeatherState? = byStop.value[uuid(1)]

  @Test
  fun fetched_isShownAndKept() = runTest {
    shown.value = listOf(morning)
    saved.value = listOf(morning)
    val weather = subject()

    assertEquals(StopWeatherState.Available(sunny), weather.state())
    assertEquals(listOf(StopWeather(uuid(1), spot("2026-12-20T01:00:00Z"), sunny)), kept.value)
  }

  @Test
  fun kept_isShownWithoutAsking() = runTest {
    kept.value = listOf(StopWeather(uuid(1), spot("2026-12-20T01:00:00Z"), rainy))
    shown.value = listOf(morning)
    saved.value = listOf(morning)
    val weather = subject()

    assertEquals(StopWeatherState.Available(rainy), weather.state())
    assertEquals(emptyList<Instant>(), asked)
  }

  @Test
  fun unsavedEdit_doesNotOverwriteKept_untilSaved() = runTest {
    val before = StopWeather(uuid(1), spot("2026-12-20T01:00:00Z"), rainy)
    kept.value = listOf(before)
    saved.value = listOf(morning)
    shown.value = listOf(noon)
    val weather = subject()

    assertEquals(StopWeatherState.Available(sunny), weather.state())
    assertEquals(listOf(before), kept.value)

    saved.value = listOf(noon)
    runCurrent()

    assertEquals(listOf(StopWeather(uuid(1), spot("2026-12-20T03:00:00Z"), sunny)), kept.value)
    assertEquals(1, asked.size)
  }

  @Test
  fun failure_retriesTwiceThenGivesUp() = runTest {
    answer = null
    shown.value = listOf(morning)
    saved.value = listOf(morning)
    val weather = subject()
    assertEquals(StopWeatherState.Loading, weather.state())

    advanceTimeBy(36_000)

    assertEquals(StopWeatherState.Unavailable, weather.state())
    assertEquals(3, asked.size)
    assertEquals(emptyList<StopWeather>(), kept.value)
  }
}
