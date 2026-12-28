package com.pathly.data.weather

import com.pathly.domain.gateway.DailyForecast
import com.pathly.domain.gateway.HourForecast
import com.pathly.domain.gateway.WeatherCondition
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
        DailyForecast(
          LocalDate.of(2026, 12, 27),
          WeatherCondition.CLEAR,
          14,
          6,
          10,
          // 降水確率は次の正時の行の値。値の欠ける時刻は落とす。
          listOf(HourForecast(10, WeatherCondition.CLEAR, 10, 20), HourForecast(11, WeatherCondition.PARTLY_CLOUDY, 11, 30)),
        ),
        DailyForecast(LocalDate.of(2026, 12, 28), WeatherCondition.RAIN, 11, -1, null, listOf(HourForecast(0, WeatherCondition.RAIN, 3, null))),
      ),
      forecasts.daily(35.0, 139.0),
    )
  }

  @Test
  fun theForecastOfATime_isTheHourThatContainsIt() = runTest {
    val day = forecasts.daily(35.0, 139.0).first()

    assertEquals(10, day.at(10 * 60 + 59)?.hour)
    assertEquals(11, day.at(11 * 60)?.hour)
    assertEquals(null, day.at(12 * 60))
  }

  @Test
  fun hours_areTheLocalTime_evenAcrossTheEndOfSummerTime() = runTest {
    // 冬時間に入った後（時差 0）に取ると、夏時間の 10/24 の 10:00 は「09:00」で返る。
    response = {
      """
        {"utc_offset_seconds":0,"timezone":"Europe/London","daily":{
          "time":["2026-10-24"],"weather_code":[0],"temperature_2m_max":[15],"temperature_2m_min":[8],
          "precipitation_probability_max":[0]
        },"hourly":{
          "time":["2026-10-24T09:00"],"weather_code":[0],"temperature_2m":[12],"precipitation_probability":[0]
        }}
      """
    }

    assertEquals(listOf(10), forecasts.daily(51.5, -0.12).single().hours.map { it.hour })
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
      {"utc_offset_seconds":32400,"timezone":"Asia/Tokyo","daily":{
        "time":["2026-12-27","2026-12-28","2026-12-29"],
        "weather_code":[0,61,null],
        "temperature_2m_max":[14.4,10.6,null],
        "temperature_2m_min":[5.5,-1.2,null],
        "precipitation_probability_max":[10,null,null]
      },"hourly":{
        "time":["2026-12-27T10:00","2026-12-27T11:00","2026-12-27T12:00","2026-12-28T00:00"],
        "weather_code":[0,2,null,61],
        "temperature_2m":[9.6,11.2,12.0,3.4],
        "precipitation_probability":[5,20,30,40]
      }}
    """
  }
}
