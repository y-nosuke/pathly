package com.pathly.presentation.plans

import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanForecastTarget
import com.pathly.domain.query.planForecastTargets
import com.pathly.domain.weather.DailyForecast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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

/** 場所の行に添える天気。出す日ではない・取っている最中の行には、そもそも無い。 */
internal sealed interface PlanForecast {
  val date: LocalDate

  data class Available(val daily: DailyForecast) : PlanForecast {
    override val date: LocalDate get() = daily.date
  }

  /** 取れなかった（オフラインなど）。 */
  data class Unavailable(override val date: LocalDate) : PlanForecast
}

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
  private var shown = emptyMap<PlanForecastTarget, PlanForecast>()

  val byItem: StateFlow<Map<Uuid, PlanForecast>> = detail
    .map { it?.let { detail -> planForecastTargets(detail, today()) }.orEmpty() }
    .distinctUntilChanged()
    .flatMapLatest { targets -> load(targets) }
    .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyMap())

  private fun Map<PlanForecastTarget, PlanForecast>.byItemId(): Map<Uuid, PlanForecast> = mapKeys { it.key.itemId }

  /** 地点ごとに並行して取り、取れた地点から順に出す（1 か所が遅くても、ほかの行は先に出る）。 */
  private fun load(targets: List<PlanForecastTarget>): Flow<Map<Uuid, PlanForecast>> = channelFlow {
    shown = shown.filterKeys { it in targets }
    send(shown.byItemId())
    targets.groupBy { it.latitude to it.longitude }.forEach { (place, atPlace) ->
      launch {
        // 予報が 1 日も返らないのは取れなかったとき。一時的な失敗で空欄のままにしないよう、間を置いて取り直す。
        for (wait in listOf(0L) + RETRY_DELAYS_MILLIS) {
          delay(wait)
          val days = forecasts.daily(place.first, place.second)
          // 取れなかった行は「取れなかった」にする（控えの 1 時間が過ぎた後の失敗で、前の値を出し続けない）。
          // 取れたのにその日が無い行（時差のある行き先の端の日）は、何も出さない。
          shown = shown - atPlace.toSet() + atPlace.mapNotNull { target ->
            val forecast = if (days.isEmpty()) {
              PlanForecast.Unavailable(target.date)
            } else {
              days.firstOrNull { it.date == target.date }?.let(PlanForecast::Available)
            }
            forecast?.let { target to it }
          }
          send(shown.byItemId())
          if (days.isNotEmpty()) break
        }
      }
    }
  }

  private companion object {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    val RETRY_DELAYS_MILLIS = listOf(5_000L, 30_000L)
  }
}
