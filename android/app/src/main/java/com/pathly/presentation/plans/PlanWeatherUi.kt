package com.pathly.presentation.plans

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.gateway.DailyForecast
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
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

@Composable
private fun colorOf(condition: WeatherCondition): Color = when (condition) {
  WeatherCondition.CLEAR, WeatherCondition.PARTLY_CLOUDY -> PathlyTheme.weatherColors.sun
  WeatherCondition.CLOUDY, WeatherCondition.FOG -> MaterialTheme.colorScheme.onSurfaceVariant
  WeatherCondition.RAIN -> PathlyTheme.weatherColors.rain
  WeatherCondition.SNOW -> PathlyTheme.weatherColors.snow
  WeatherCondition.THUNDER -> PathlyTheme.weatherColors.thunder
}

/** 読み上げの文。「晴れ、最高14度、最低6度、降水確率10%」。 */
internal fun forecastDescription(forecast: DailyForecast): String = listOfNotNull(
  forecast.condition.label,
  "最高${forecast.maxCelsius}度",
  "最低${forecast.minCelsius}度",
  forecast.precipitationPercent?.let { "降水確率$it%" },
).joinToString("、")

@DrawableRes
private fun iconOf(condition: WeatherCondition): Int = when (condition) {
  WeatherCondition.CLEAR -> R.drawable.ic_weather_clear
  WeatherCondition.PARTLY_CLOUDY -> R.drawable.ic_weather_partly_cloudy
  WeatherCondition.CLOUDY -> R.drawable.ic_weather_cloudy
  WeatherCondition.FOG -> R.drawable.ic_weather_fog
  WeatherCondition.RAIN -> R.drawable.ic_weather_rain
  WeatherCondition.SNOW -> R.drawable.ic_weather_snow
  WeatherCondition.THUNDER -> R.drawable.ic_weather_thunder
}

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
    val reserved = spacing + ForecastIconSize.roundToPx()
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

private val ForecastIconSize = 20.dp
private val LoadingSize = 14.dp

private const val UNAVAILABLE_TEXT = "天気を取れませんでした"

/** 天気のアイコンと数字（取っている最中は回る印、取れなかった行は「？」の印と一言）。**幅に入りきらなければ文字を省いてアイコンを残す**。 */
@Composable
internal fun ForecastBadge(forecast: PlanForecast, modifier: Modifier = Modifier) {
  val description = when (forecast) {
    is PlanForecast.Available -> forecastDescription(forecast.daily)
    is PlanForecast.Loading -> "天気を取っています"
    is PlanForecast.Unavailable -> UNAVAILABLE_TEXT
  }
  SubcomposeLayout(
    modifier = modifier
      .testTag("planForecast")
      .clearAndSetSemantics { contentDescription = description },
  ) { constraints ->
    val unbounded = Constraints()
    val full = subcompose("full") { ForecastContent(forecast, withText = true) }.first().measure(unbounded)
    val shown = if (full.width <= constraints.maxWidth) {
      full
    } else {
      subcompose("icon") { ForecastContent(forecast, withText = false) }.first().measure(unbounded)
    }
    val width = shown.width.coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(width, shown.height) { shown.placeRelative(0, 0) }
  }
}

@Composable
private fun ForecastContent(forecast: PlanForecast, withText: Boolean) {
  if (forecast is PlanForecast.Loading) {
    Box(modifier = Modifier.size(ForecastIconSize), contentAlignment = Alignment.Center) {
      CircularProgressIndicator(modifier = Modifier.size(LoadingSize), strokeWidth = 2.dp)
    }
    return
  }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(
      painterResource(
        when (forecast) {
          is PlanForecast.Available -> iconOf(forecast.daily.condition)
          is PlanForecast.Loading -> error("取っている最中はアイコンを出さない")
          is PlanForecast.Unavailable -> R.drawable.ic_help
        },
      ),
      contentDescription = null,
      modifier = Modifier.size(ForecastIconSize),
      tint = when (forecast) {
        is PlanForecast.Available -> colorOf(forecast.daily.condition)

        is PlanForecast.Loading,
        is PlanForecast.Unavailable,
        -> MaterialTheme.colorScheme.onSurfaceVariant
      },
    )
    if (withText) {
      Spacer(modifier = Modifier.width(PathlySpacing.xs))
      Text(
        text = when (forecast) {
          is PlanForecast.Available -> forecastNumbers(forecast.daily, PathlyTheme.weatherColors)

          is PlanForecast.Loading,
          is PlanForecast.Unavailable,
          -> AnnotatedString(UNAVAILABLE_TEXT)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

/** 予報の出典（CC BY 4.0 の表示。押すと Open-Meteo のページを開く）。 */
@Composable
internal fun ForecastCredit() {
  val uriHandler = LocalUriHandler.current
  Text(
    text = "天気: Open-Meteo.com",
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier
      .clip(MaterialTheme.shapes.small)
      .clickable(onClickLabel = "Open-Meteo のページを開く") {
        // 開けるアプリが無い端末では openUri が例外を投げる。何もしない。
        runCatching { uriHandler.openUri("https://open-meteo.com/") }
      }
      .padding(vertical = PathlySpacing.xs)
      .testTag("planForecastCredit"),
  )
}
