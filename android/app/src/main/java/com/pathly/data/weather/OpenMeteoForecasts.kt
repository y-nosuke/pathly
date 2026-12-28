package com.pathly.data.weather

import android.os.SystemClock
import com.pathly.domain.gateway.DailyForecast
import com.pathly.domain.gateway.HourForecast
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.query.FORECAST_DAYS
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * [Open-Meteo](https://open-meteo.com/) の天気予報（→ adr/0085）。
 * **座標は小数 2 桁（約 1km）に丸めて送る**。取れた予報は [CACHE_MILLIS] の間だけメモリに覚える（失敗は覚えない）。
 */
class OpenMeteoForecasts(
  private val fetch: suspend (String) -> String,
  private val nowMillis: () -> Long,
) : WeatherForecasts {

  @Inject
  constructor() : this(::httpGet, SystemClock::elapsedRealtime)

  private class Cached(val fetchedAt: Long, val days: List<DailyForecast>)

  private val cache = ConcurrentHashMap<String, Cached>()

  // 通信は呼び手と切り離して走らせる: 呼び手の取り消し（添える行が変わった）は待つのをやめるだけで、次の取得を止めない
  // （ソケットの読み取りは取り消せないため）。同じ地点の取得中は相乗りする。
  private val requests = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  private val inFlight = ConcurrentHashMap<String, Deferred<List<DailyForecast>>>()
  private val logger = Logger("OpenMeteoForecasts")

  override suspend fun daily(latitude: Double, longitude: Double): List<DailyForecast> {
    val query = String.format(Locale.US, "latitude=%.2f&longitude=%.2f", latitude, longitude)
    cache[query]?.let { if (nowMillis() - it.fetchedAt < CACHE_MILLIS) return it.days }
    val request = inFlight.computeIfAbsent(query) { requests.async(start = CoroutineStart.LAZY) { request(query) } }
    // 待ち手が全員いなくなっても、終われば取得中の表から外す。
    request.invokeOnCompletion { inFlight.remove(query, request) }
    return request.await()
  }

  private suspend fun request(query: String): List<DailyForecast> = try {
    val days = parse(fetch("$ENDPOINT?$query&$PARAMETERS"))
    // 使える日が 1 つも無い応答は失敗と同じ扱いなので覚えない（取り直せるように）。
    if (days.isNotEmpty()) cache[query] = Cached(nowMillis(), days)
    days
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    // 例外の文には URL（座標）が入りうるので、種類だけを出す。
    logger.w("天気予報を取れなかった: ${e.javaClass.simpleName}")
    emptyList()
  }

  private fun parse(body: String): List<DailyForecast> {
    val root = Json.parseToJsonElement(body).jsonObject
    val hours = parseHours(root)
    val daily = root.getValue("daily").jsonObject
    fun column(name: String): JsonArray = daily.getValue(name).jsonArray
    val dates = column("time")
    val codes = column("weather_code")
    val max = column("temperature_2m_max")
    val min = column("temperature_2m_min")
    val precipitation = column("precipitation_probability_max")
    // 予報の端の日は値が欠ける（null）ことがある。区分と気温がそろう日だけを返す。
    return dates.indices.mapNotNull { i ->
      val date = LocalDate.parse(dates[i].jsonPrimitive.content)
      DailyForecast(
        date = date,
        condition = codes[i].jsonPrimitive.intOrNull?.let(::conditionOf) ?: return@mapNotNull null,
        maxCelsius = max[i].jsonPrimitive.doubleOrNull?.roundToInt() ?: return@mapNotNull null,
        minCelsius = min[i].jsonPrimitive.doubleOrNull?.roundToInt() ?: return@mapNotNull null,
        precipitationPercent = precipitation[i].jsonPrimitive.intOrNull,
        hours = hours[date].orEmpty(),
      )
    }
  }

  private fun parseHours(root: JsonObject): Map<LocalDate, List<HourForecast>> {
    val hourly = root.getValue("hourly").jsonObject
    fun column(name: String): JsonArray = hourly.getValue(name).jsonArray
    // 時刻は応答全体で 1 つの時差（取った時点のもの）で返る。夏時間の切り替えの先の日もずれないよう、現地の時刻に直す。
    val offset = ZoneOffset.ofTotalSeconds(root.getValue("utc_offset_seconds").jsonPrimitive.int)
    val zone = ZoneId.of(root.getValue("timezone").jsonPrimitive.content)
    val times = column("time").map { LocalDateTime.parse(it.jsonPrimitive.content).toInstant(offset).atZone(zone).toLocalDateTime() }
    val codes = column("weather_code")
    val temperatures = column("temperature_2m")
    val precipitation = column("precipitation_probability")
    return times.indices.mapNotNull { i ->
      times[i].toLocalDate() to HourForecast(
        hour = times[i].hour,
        condition = codes[i].jsonPrimitive.intOrNull?.let(::conditionOf) ?: return@mapNotNull null,
        celsius = temperatures[i].jsonPrimitive.doubleOrNull?.roundToInt() ?: return@mapNotNull null,
        // 降水確率は「その時刻までの 1 時間」の値なので、次の正時の行を読む。
        precipitationPercent = precipitation.getOrNull(i + 1)?.jsonPrimitive?.intOrNull,
      )
    }.groupBy({ it.first }, { it.second })
  }

  private companion object {
    const val ENDPOINT = "https://api.open-meteo.com/v1/forecast"
    const val PARAMETERS =
      "daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
        "&hourly=weather_code,temperature_2m,precipitation_probability&timezone=auto&forecast_days=$FORECAST_DAYS"
    const val CACHE_MILLIS = 60 * 60 * 1000L
  }
}

/** WMO の天気コード → 区分（知らないコードは null）。 */
internal fun conditionOf(code: Int): WeatherCondition? = when (code) {
  0, 1 -> WeatherCondition.CLEAR
  2 -> WeatherCondition.PARTLY_CLOUDY
  3 -> WeatherCondition.CLOUDY
  45, 48 -> WeatherCondition.FOG
  in 51..67, in 80..82 -> WeatherCondition.RAIN
  in 71..77, 85, 86 -> WeatherCondition.SNOW
  in 95..99 -> WeatherCondition.THUNDER
  else -> null
}

private const val TIMEOUT_MILLIS = 10_000

internal suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
  val connection = URL(url).openConnection() as HttpURLConnection
  try {
    connection.connectTimeout = TIMEOUT_MILLIS
    connection.readTimeout = TIMEOUT_MILLIS
    connection.inputStream.bufferedReader().use { it.readText() }
  } finally {
    connection.disconnect()
  }
}
