package com.pathly.presentation.plans

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import com.pathly.domain.gateway.DailyForecast
import com.pathly.presentation.common.WeatherBadge
import com.pathly.presentation.common.WeatherBadgeState
import com.pathly.presentation.common.WeatherIconSize
import com.pathly.ui.theme.PathlyWeatherColors

/** 「14°/6° ☂10%」。最高気温・最低気温・降水確率に色を付ける。降水確率が取れなければ気温だけ。 */
private fun forecastNumbers(forecast: DailyForecast, colors: PathlyWeatherColors): AnnotatedString = buildAnnotatedString {
  withStyle(SpanStyle(color = colors.high)) { append("${forecast.maxCelsius}°") }
  append("/")
  withStyle(SpanStyle(color = colors.low)) { append("${forecast.minCelsius}°") }
  forecast.precipitationPercent?.let {
    append(" ")
    withStyle(SpanStyle(color = colors.rain)) { append("☂$it%") }
  }
}

/** 読み上げの文。「晴れ、最高14度、最低6度、降水確率10%」。 */
internal fun forecastDescription(forecast: DailyForecast): String = listOfNotNull(
  forecast.condition.label,
  "最高${forecast.maxCelsius}度",
  "最低${forecast.minCelsius}度",
  forecast.precipitationPercent?.let { "降水確率$it%" },
).joinToString("、")

/**
 * [lead]（行の時刻）の後ろに [gap] を空けて天気を添える。**アイコンの幅を先に残して** [lead] を測るので、
 * 文字が大きくても天気が消えない。
 */
@Composable
internal fun WithForecast(forecast: PlanForecast, gap: Dp, modifier: Modifier = Modifier, lead: @Composable () -> Unit) {
  Layout(
    content = {
      lead()
      ForecastBadge(forecast)
    },
    modifier = modifier,
  ) { measurables, constraints ->
    val spacing = gap.roundToPx()
    val reserved = spacing + WeatherIconSize.roundToPx()
    val leading = measurables[0].measure(Constraints(maxWidth = (constraints.maxWidth - reserved).coerceAtLeast(0)))
    val badge = measurables[1].measure(Constraints(maxWidth = (constraints.maxWidth - leading.width - spacing).coerceAtLeast(0)))
    val width = constraints.constrainWidth(leading.width + spacing + badge.width)
    val height = constraints.constrainHeight(maxOf(leading.height, badge.height))
    layout(width, height) {
      leading.placeRelative(0, (height - leading.height) / 2)
      badge.placeRelative(leading.width + spacing, (height - badge.height) / 2)
    }
  }
}

/** 場所の行の天気。 */
@Composable
internal fun ForecastBadge(forecast: PlanForecast, modifier: Modifier = Modifier) {
  val badge = when (forecast) {
    is PlanForecast.Available -> WeatherBadgeState.Available(
      condition = forecast.daily.condition,
      numbers = { forecastNumbers(forecast.daily, it) },
      description = forecastDescription(forecast.daily),
    )

    is PlanForecast.Loading -> WeatherBadgeState.Loading

    is PlanForecast.Unavailable -> WeatherBadgeState.Unavailable
  }
  WeatherBadge(badge, testTag = "planForecast", modifier = modifier)
}
