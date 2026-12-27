package com.pathly.data.weather

import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.WeatherCondition
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** 過ぎた時刻の天気の取り方。→ docs/specs/tracks.md の「立ち寄りの天気」 */
class OpenMeteoHistoryTest {

  private val urls = mutableListOf<String>()
  private var response: () -> String = { body(codes = "61,3", temperatures = "7.6,8.0", precipitation = "0.0,1.4") }
  private val history = OpenMeteoHistory { url ->
    urls += url
    response()
  }

  private val hour = Instant.parse("2026-12-20T23:00:00Z")

  private fun body(codes: String, temperatures: String, precipitation: String) = """
    {"hourly":{"time":[${hour.epochSecond},${hour.epochSecond + 3600}],
    "weather_code":[$codes],"temperature_2m":[$temperatures],"precipitation":[$precipitation]}}
  """.trimIndent()

  @Test
  fun readsTheHour_andPrecipitationFromTheNextRow() = runTest {
    assertEquals(HourlyWeather(WeatherCondition.RAIN, 8, 1.4), history.at(35.325678, 139.556123, hour))

    val url = urls.single()
    assertTrue(url.contains("latitude=35.33&longitude=139.56"))
    // 次の正時が翌日になるので、2 日ぶんを頼む。
    assertTrue(url.contains("start_date=2026-12-20&end_date=2026-12-21"))
  }

  @Test
  fun missingValue_isNull() = runTest {
    response = { body(codes = "null,3", temperatures = "7.6,8.0", precipitation = "0.0,0.0") }

    assertNull(history.at(35.0, 139.0, hour))
  }

  @Test
  fun failure_isNull() = runTest {
    response = { throw IOException() }

    assertNull(history.at(35.0, 139.0, hour))
  }
}
