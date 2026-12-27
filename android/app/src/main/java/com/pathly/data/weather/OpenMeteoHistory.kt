package com.pathly.data.weather

import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.WeatherHistory
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * [Open-Meteo](https://open-meteo.com/) の Historical Forecast API（過去に出た予報の控え → adr/0086）。
 * 時刻は UNIX 時間（UTC）でやり取りするので、地点の時差を考えなくてよい。控えは持たない（取れた値は呼び手が残す）。
 */
class OpenMeteoHistory(private val fetch: suspend (String) -> String) : WeatherHistory {

  @Inject
  constructor() : this(::httpGet)

  private val logger = Logger("OpenMeteoHistory")

  override suspend fun at(latitude: Double, longitude: Double, hour: Instant): HourlyWeather? = try {
    // 降水量は「その時刻までの 1 時間」の値なので、次の正時の行も読む（日をまたぐことがある）。
    val next = hour.plus(1, ChronoUnit.HOURS)
    val query = String.format(Locale.US, "latitude=%.2f&longitude=%.2f", latitude, longitude)
    val days = "start_date=${hour.utcDate()}&end_date=${next.utcDate()}"
    parse(fetch("$ENDPOINT?$query&$days&$PARAMETERS"), hour, next)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    // 例外の文には URL（座標）が入りうるので、種類だけを出す。
    logger.w("過去の天気を取れなかった: ${e.javaClass.simpleName}")
    null
  }

  private fun parse(body: String, hour: Instant, next: Instant): HourlyWeather? {
    val hourly = Json.parseToJsonElement(body).jsonObject.getValue("hourly").jsonObject
    fun column(name: String) = hourly.getValue(name).jsonArray
    val times = column("time").map { it.jsonPrimitive.longOrNull }
    val at = times.indexOf(hour.epochSecond).takeIf { it >= 0 } ?: return null
    val after = times.indexOf(next.epochSecond)
    return HourlyWeather(
      condition = column("weather_code")[at].jsonPrimitive.intOrNull?.let(::conditionOf) ?: return null,
      celsius = column("temperature_2m")[at].jsonPrimitive.doubleOrNull?.roundToInt() ?: return null,
      precipitationMm = after.takeIf { it >= 0 }?.let { column("precipitation")[it].jsonPrimitive.doubleOrNull } ?: 0.0,
    )
  }

  private fun Instant.utcDate() = atZone(ZoneOffset.UTC).toLocalDate()

  private companion object {
    const val ENDPOINT = "https://historical-forecast-api.open-meteo.com/v1/forecast"
    const val PARAMETERS = "hourly=weather_code,temperature_2m,precipitation&timeformat=unixtime"
  }
}
