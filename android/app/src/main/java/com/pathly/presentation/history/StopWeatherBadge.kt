package com.pathly.presentation.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.pathly.domain.gateway.HourlyWeather
import com.pathly.presentation.common.WeatherBadge
import com.pathly.presentation.common.WeatherBadgeState
import com.pathly.ui.theme.PathlyWeatherColors
import java.util.Locale
import kotlin.math.roundToInt

/** 降水量の表記。1mm に満たなければ小数 1 桁（「0.4mm」）。降っていなければ null。 */
internal fun precipitationText(millimeters: Double): String? = when {
  millimeters < 0.05 -> null
  millimeters < 0.95 -> String.format(Locale.US, "%.1fmm", millimeters)
  else -> "${millimeters.roundToInt()}mm"
}

/** 読み上げの文。「晴れ、8度」「雨、6度、降水量2mm」。 */
internal fun stopWeatherDescription(weather: HourlyWeather): String = listOfNotNull(
  weather.condition.label,
  "${weather.celsius}度",
  precipitationText(weather.precipitationMm)?.let { "降水量$it" },
).joinToString("、")

/** 「8° ☂2mm」。 */
private fun numbers(weather: HourlyWeather, colors: PathlyWeatherColors): AnnotatedString = buildAnnotatedString {
  append("${weather.celsius}°")
  precipitationText(weather.precipitationMm)?.let {
    append(" ")
    withStyle(SpanStyle(color = colors.rain)) { append("☂$it") }
  }
}

/** 立ち寄りの行の天気。 */
@Composable
internal fun StopWeatherBadge(state: StopWeatherState, modifier: Modifier = Modifier) {
  val badge = when (state) {
    is StopWeatherState.Available -> WeatherBadgeState.Available(
      condition = state.weather.condition,
      numbers = { numbers(state.weather, it) },
      description = stopWeatherDescription(state.weather),
    )

    StopWeatherState.Loading -> WeatherBadgeState.Loading

    StopWeatherState.Unavailable -> WeatherBadgeState.Unavailable
  }
  WeatherBadge(badge, testTag = "stopWeather", modifier = modifier)
}
