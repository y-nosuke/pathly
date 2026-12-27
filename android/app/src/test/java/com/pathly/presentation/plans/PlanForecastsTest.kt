package com.pathly.presentation.plans

import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.weather.DailyForecast
import com.pathly.domain.weather.WeatherCondition
import com.pathly.testing.uuid
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.Date

/** 詳細に出す天気の取り直し。→ docs/specs/plans.md の「天気予報」 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanForecastsTest {

  private val today = LocalDate.of(2026, 12, 27)

  /** 緯度を最高気温にして返す（どの地点の予報かを見分ける）。応答に 1 秒かかる。 */
  private val gateway = object : WeatherForecasts {
    override suspend fun daily(latitude: Double, longitude: Double): List<DailyForecast> {
      delay(1_000)
      return listOf(DailyForecast(today, WeatherCondition.CLEAR, latitude.toInt(), 0, null))
    }
  }

  private fun detail(latitude: Double) = PlanDetail(
    PlanView(uuid(1), "計画", null, today, 1, Date(0), Date(0)),
    listOf(PlanItemView(uuid(2), uuid(1), 1, 0, PlanPlace(uuid(3), "場所", latitude, 139.0), null, null, null, null)),
  )

  @Test
  fun changingThePlace_hidesTheOldForecast_untilTheNewOneArrives() = runTest {
    val detail = MutableStateFlow<PlanDetail?>(detail(35.0))
    val forecasts = PlanForecasts(detail, gateway, backgroundScope, today = { today })
    backgroundScope.launch { forecasts.byItem.collect {} }
    advanceUntilIdle()
    advanceTimeBy(1_100)
    assertEquals(35, forecasts.byItem.value[uuid(2)]?.maxCelsius)

    detail.value = detail(43.0)
    advanceTimeBy(500)
    assertEquals(null, forecasts.byItem.value[uuid(2)])

    advanceTimeBy(600)
    assertEquals(43, forecasts.byItem.value[uuid(2)]?.maxCelsius)
  }
}
