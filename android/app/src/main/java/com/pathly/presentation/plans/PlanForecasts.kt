package com.pathly.presentation.plans

import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanForecastTarget
import com.pathly.domain.query.planForecastTargets
import com.pathly.domain.weather.DailyForecast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import java.time.LocalDate

/**
 * 計画の日ごとの天気予報（何日目 → 予報）。出す日や地点が変わったとき・画面に戻ったときに取り直す
 * （通信を減らすのは [WeatherForecasts] の控え。→ docs/specs/plans.md の「天気予報」）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PlanForecasts(
  detail: Flow<PlanDetail?>,
  private val forecasts: WeatherForecasts,
  scope: CoroutineScope,
  today: () -> LocalDate = LocalDate::now,
) {
  // 出している予報を、出す日と地点ごとに覚える（地点や日付が変わった日の前の予報は、取り直しを待たずに消すため）。
  private var shown = emptyMap<PlanForecastTarget, DailyForecast>()

  val byDay: StateFlow<Map<Int, DailyForecast>> = detail
    .map { it?.let { detail -> planForecastTargets(detail, today()) }.orEmpty() }
    .distinctUntilChanged()
    .transformLatest { targets ->
      shown = shown.filterKeys { it in targets }
      emit(shown.byDayOfPlan())
      shown = load(targets)
      emit(shown.byDayOfPlan())
    }
    .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyMap())

  private fun Map<PlanForecastTarget, DailyForecast>.byDayOfPlan(): Map<Int, DailyForecast> = mapKeys { it.key.day }

  /** 地点ごとに並行して取る（同じ地点の日は 1 回）。 */
  private suspend fun load(targets: List<PlanForecastTarget>): Map<PlanForecastTarget, DailyForecast> = coroutineScope {
    val byPlace = targets.map { it.latitude to it.longitude }.distinct()
      .associateWith { (latitude, longitude) -> async { forecasts.daily(latitude, longitude) } }
    targets.mapNotNull { target ->
      byPlace.getValue(target.latitude to target.longitude).await().firstOrNull { it.date == target.date }?.let { target to it }
    }.toMap()
  }

  private companion object {
    const val STOP_TIMEOUT_MILLIS = 5_000L
  }
}
