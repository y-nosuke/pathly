package com.pathly.data.weather

import com.pathly.domain.weather.DailyForecast
import com.pathly.domain.weather.WeatherCondition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

/** 天気予報の取り方。→ docs/specs/plans.md の「天気予報」 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenMeteoForecastsTest {

  private val urls = mutableListOf<String>()
  private var now = 0L
  private var response: () -> String = { BODY }
  private val forecasts = OpenMeteoForecasts(
    fetch = { url ->
      urls += url
      response()
    },
    nowMillis = { now },
  )

  @Test
  fun readsDays_andSkipsDaysWithMissingValues() = runTest {
    assertEquals(
      listOf(
        DailyForecast(LocalDate.of(2026, 12, 27), WeatherCondition.CLEAR, 14, 6, 10),
        DailyForecast(LocalDate.of(2026, 12, 28), WeatherCondition.RAIN, 11, -1, null),
      ),
      forecasts.daily(35.0, 139.0),
    )
  }

  @Test
  fun sendsCoordinates_roundedToTwoDecimals() = runTest {
    forecasts.daily(35.325678, 139.556123)

    assertTrue(urls.single().contains("latitude=35.33&longitude=139.56"))
    assertFalse(urls.single().contains("35.325678"))
  }

  @Test
  fun keepsTheForecast_forAnHour() = runTest {
    forecasts.daily(35.001, 139.0)
    now = 59 * 60 * 1000L
    forecasts.daily(35.002, 139.0)
    assertEquals(1, urls.size)

    now = 60 * 60 * 1000L
    forecasts.daily(35.001, 139.0)
    assertEquals(2, urls.size)
  }

  @Test
  fun cancellingOneWaiter_doesNotStopTheRequest_andTheSamePlaceSharesIt() = runTest {
    val gate = CompletableDeferred<Unit>()
    var calls = 0
    val slow = OpenMeteoForecasts(
      fetch = {
        calls++
        gate.await()
        BODY
      },
      nowMillis = { 0L },
    )

    val first = launch(UnconfinedTestDispatcher(testScheduler)) { slow.daily(35.0, 139.0) }
    val second = async(UnconfinedTestDispatcher(testScheduler)) { slow.daily(35.001, 139.0) }
    first.cancel()
    gate.complete(Unit)

    assertEquals(2, second.await().size)
    assertEquals(1, calls)
  }

  @Test
  fun aFailure_returnsNothing_andIsNotKept() = runTest {
    response = { throw IOException("offline") }
    assertEquals(emptyList<DailyForecast>(), forecasts.daily(35.0, 139.0))

    response = { BODY }
    assertEquals(2, forecasts.daily(35.0, 139.0).size)
  }

  @Test
  fun weatherCodes_mapToConditions() {
    val expected = mapOf(
      WeatherCondition.CLEAR to listOf(0, 1),
      WeatherCondition.PARTLY_CLOUDY to listOf(2),
      WeatherCondition.CLOUDY to listOf(3),
      WeatherCondition.FOG to listOf(45, 48),
      WeatherCondition.RAIN to listOf(51, 57, 61, 67, 80, 82),
      WeatherCondition.SNOW to listOf(71, 77, 85, 86),
      WeatherCondition.THUNDER to listOf(95, 96, 99),
    )
    expected.forEach { (condition, codes) -> codes.forEach { assertEquals("code $it", condition, conditionOf(it)) } }
    assertEquals(null, conditionOf(4))
  }

  private companion object {
    const val BODY = """
      {"daily":{
        "time":["2026-12-27","2026-12-28","2026-12-29"],
        "weather_code":[0,61,null],
        "temperature_2m_max":[14.4,10.6,null],
        "temperature_2m_min":[5.5,-1.2,null],
        "precipitation_probability_max":[10,null,null]
      }}
    """
  }
}
