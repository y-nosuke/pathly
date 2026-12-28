package com.pathly.presentation.history

import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.WeatherHistory
import com.pathly.domain.query.StopView
import com.pathly.domain.query.stopWeatherTargets
import com.pathly.domain.weather.StopWeather
import com.pathly.domain.weather.StopWeatherStore
import com.pathly.domain.weather.WeatherSpot
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import kotlin.uuid.Uuid

/** 立ち寄りの行に添える天気。天気を添えない行には、そもそも無い。 */
sealed interface StopWeatherState {
  data class Available(val weather: HourlyWeather) : StopWeatherState

  /** 取っている最中（取り直しを待っている間も）。 */
  data object Loading : StopWeatherState

  /** 取り直しても取れなかった（オフラインなど）。 */
  data object Unavailable : StopWeatherState
}

/**
 * 経路詳細の立ち寄りの天気（立ち寄りの id → 天気 → docs/specs/tracks.md の「立ち寄りの天気」）。
 *
 * 残してある天気が今の立ち寄り（正時と地点）に合えばそれを出し、無いものだけを取る。取れた天気は**保存済みの立ち寄り**に
 * 合うものだけを残す（下書きで足した立ち寄りは経路を保存した後に。下書きで直した立ち寄りは、残してある天気を上書きしない）。
 *
 * @param shownStops 画面に出している立ち寄り（下書きを当てた姿）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TrackStopWeather(
  trackId: Flow<Uuid?>,
  private val shownStops: Flow<List<StopView>>,
  private val savedStops: Flow<List<StopView>>,
  private val history: WeatherHistory,
  private val store: StopWeatherStore,
  scope: CoroutineScope,
  private val now: () -> Instant = Instant::now,
) {
  private val logger = Logger("TrackStopWeather")

  // 立ち寄りの多い経路でも、問い合わせを一斉に送らない（天気サービスの回数の制限に当たらないように）。
  private val requests = Semaphore(MAX_REQUESTS)

  // 取れた天気。画面を離れて戻っても取り直さず、下書きの立ち寄りを保存したときにはここから残す。
  private val fetched = MutableStateFlow<Map<WeatherSpot, HourlyWeather>>(emptyMap())

  val byStop: StateFlow<Map<Uuid, StopWeatherState>> = trackId
    .filterNotNull()
    .distinctUntilChanged()
    .flatMapLatest { load(it) }
    .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyMap())

  private fun load(trackId: Uuid): Flow<Map<Uuid, StopWeatherState>> = channelFlow {
    val stored = store.observeOfTrack(trackId).map { list -> list.associateBy { it.stopId } }.shareIn(this, SharingStarted.Eagerly, replay = 1)
    val targets = shownStops.map { stopWeatherTargets(it, now()) }.distinctUntilChanged().shareIn(this, SharingStarted.Eagerly, replay = 1)
    val failed = MutableStateFlow<Set<WeatherSpot>>(emptySet())

    launch {
      // 同じ「いつ・どこ」は 1 度だけ取る。取り直しが尽きたものは、この画面を開き直すまで取らない。
      val requested = mutableSetOf<WeatherSpot>()
      combine(targets, stored) { shown, kept -> shown.filter { kept[it.stopId]?.spot != it.spot }.map { it.spot } }
        .collect { missing ->
          missing.filter { it !in fetched.value && requested.add(it) }.forEach { spot -> launch { fetch(spot, failed) } }
        }
    }
    launch {
      combine(savedStops, stored, fetched) { saved, kept, got ->
        stopWeatherTargets(saved, now()).mapNotNull { target ->
          got[target.spot]?.takeIf { kept[target.stopId]?.spot != target.spot }?.let { StopWeather(target.stopId, target.spot, it) }
        }
      }.collect { list -> list.forEach { save(it) } }
    }
    combine(targets, stored, fetched, failed) { shown, kept, got, gaveUp ->
      shown.associate { target ->
        val weather = kept[target.stopId]?.takeIf { it.spot == target.spot }?.weather ?: got[target.spot]
        target.stopId to when {
          weather != null -> StopWeatherState.Available(weather)
          target.spot in gaveUp -> StopWeatherState.Unavailable
          else -> StopWeatherState.Loading
        }
      }
    }.collect { send(it) }
  }

  private suspend fun fetch(spot: WeatherSpot, failed: MutableStateFlow<Set<WeatherSpot>>) {
    for (wait in listOf(0L) + RETRY_DELAYS_MILLIS) {
      delay(wait)
      val weather = requests.withPermit { history.at(spot.latitude, spot.longitude, spot.hour) } ?: continue
      fetched.update { it + (spot to weather) }
      return
    }
    failed.update { it + spot }
  }

  private suspend fun save(weather: StopWeather) {
    try {
      store.save(weather)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // 残せなくても表示はできる（次に開いたときに取り直す）。文には座標が入りうるので、種類だけを出す。
      logger.w("立ち寄りの天気を残せなかった: ${e.javaClass.simpleName}")
    }
  }

  private companion object {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val MAX_REQUESTS = 4
    val RETRY_DELAYS_MILLIS = listOf(5_000L, 30_000L)
  }
}
