package com.pathly.presentation.plans

import com.pathly.domain.gateway.DailyForecast
import com.pathly.domain.gateway.HourForecast
import com.pathly.domain.gateway.WeatherCondition
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** 場所の行に出す天気の選び方。→ docs/specs/plans.md の「天気予報」 */
class PlanWeatherUiTest {

  private val daily = DailyForecast(
    LocalDate.of(2026, 12, 27),
    WeatherCondition.RAIN,
    14,
    6,
    60,
    listOf(HourForecast(10, WeatherCondition.CLEAR, 8, 10)),
  )

  @Test
  fun aRowWithATime_showsTheForecastOfThatHour() {
    val badge = availableBadge(daily, 10 * 60 + 30)

    assertEquals(WeatherCondition.CLEAR, badge.condition)
    assertEquals("晴れ、8度、降水確率10%", badge.description)
  }

  @Test
  fun aRowWithoutATime_orWithoutThatHour_showsTheDaysForecast() {
    listOf(null, 11 * 60).forEach {
      assertEquals("雨、最高14度、最低6度、降水確率60%", availableBadge(daily, it).description)
    }
  }
}
