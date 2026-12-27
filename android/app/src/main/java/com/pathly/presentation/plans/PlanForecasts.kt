package com.pathly.presentation.plans

import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanForecastTarget
import com.pathly.domain.query.planForecastTargets
import com.pathly.domain.weather.DailyForecast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 計画の場所の行に添える天気予報（行の id → 予報）。添える行や地点が変わったとき・画面に戻ったときに取り直す
 * （通信を減らすのは [WeatherForecasts] の控え。→ docs/specs/plans.md の「天気予報」）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PlanForecasts(
  detail: Flow<PlanDetail?>,
  private val forecasts: WeatherForecasts,
  scope: CoroutineScope,
  today: () -> LocalDate = LocalDate::now,
) {
  // 出している予報を、行・日付・地点ごとに覚える（地点や日付が変わった行の前の予報は、取り直しを待たずに消すため）。
  private var shown = emptyMap<PlanForecastTarget, DailyForecast>()

  val byItem: StateFlow<Map<Uuid, DailyForecast>> = detail
    .map { it?.let { detail -> planForecastTargets(detail, today()) }.orEmpty() }
    .distinctUntilChanged()
    .flatMapLatest { targets -> load(targets) }
    .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyMap())

  private fun Map<PlanForecastTarget, DailyForecast>.byItemId(): Map<Uuid, DailyForecast> = mapKeys { it.key.itemId }

  /** 地点ごとに並行して取り、取れた地点から順に出す（1 か所が遅くても、ほかの行は先に出る）。 */
  private fun load(targets: List<PlanForecastTarget>): Flow<Map<Uuid, DailyForecast>> = channelFlow {
    shown = shown.filterKeys { it in targets }
    send(shown.byItemId())
    targets.groupBy { it.latitude to it.longitude }.forEach { (place, atPlace) ->
      launch {
        val days = forecasts.daily(place.first, place.second)
        // 取れなかった行は消す（控えの 1 時間が過ぎた後の失敗で、前の値を出し続けない）。
        shown = shown - atPlace.toSet() + atPlace.mapNotNull { target -> days.firstOrNull { it.date == target.date }?.let { target to it } }
        send(shown.byItemId())
      }
    }
  }

  private companion object {
    const val STOP_TIMEOUT_MILLIS = 5_000L
  }
}
