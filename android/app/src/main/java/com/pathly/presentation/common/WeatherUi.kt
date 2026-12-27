package com.pathly.presentation.common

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
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
import com.pathly.ui.theme.PathlyWeatherColors

// 天気の見せ方（計画の場所の行と、経路詳細の立ち寄りの行で同じ）。

/** 天気の印に出す中身。 */
internal sealed interface WeatherBadgeState {
  /** [numbers] は気温などの数字（色を付ける）、[description] は読み上げの文。 */
  data class Available(
    val condition: WeatherCondition,
    val numbers: (PathlyWeatherColors) -> AnnotatedString,
    val description: String,
  ) : WeatherBadgeState

  data object Loading : WeatherBadgeState

  data object Unavailable : WeatherBadgeState
}

internal val WeatherIconSize = 20.dp
private val LoadingSize = 14.dp

private const val UNAVAILABLE_TEXT = "天気を取れませんでした"

@Composable
private fun colorOf(condition: WeatherCondition): Color = when (condition) {
  WeatherCondition.CLEAR, WeatherCondition.PARTLY_CLOUDY -> PathlyTheme.weatherColors.sun
  WeatherCondition.CLOUDY, WeatherCondition.FOG -> MaterialTheme.colorScheme.onSurfaceVariant
  WeatherCondition.RAIN -> PathlyTheme.weatherColors.rain
  WeatherCondition.SNOW -> PathlyTheme.weatherColors.snow
  WeatherCondition.THUNDER -> PathlyTheme.weatherColors.thunder
}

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

/** 天気のアイコンと数字（取っている最中は回る印、取れなかった行は「？」の印と一言）。**幅に入りきらなければ文字を省いてアイコンを残す**。 */
@Composable
internal fun WeatherBadge(state: WeatherBadgeState, testTag: String, modifier: Modifier = Modifier) {
  val description = when (state) {
    is WeatherBadgeState.Available -> state.description
    WeatherBadgeState.Loading -> "天気を取っています"
    WeatherBadgeState.Unavailable -> UNAVAILABLE_TEXT
  }
  SubcomposeLayout(
    modifier = modifier
      .testTag(testTag)
      .clearAndSetSemantics { contentDescription = description },
  ) { constraints ->
    val unbounded = Constraints()
    val full = subcompose("full") { WeatherContent(state, withText = true) }.first().measure(unbounded)
    val shown = if (full.width <= constraints.maxWidth) {
      full
    } else {
      subcompose("icon") { WeatherContent(state, withText = false) }.first().measure(unbounded)
    }
    val width = shown.width.coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(width, shown.height) { shown.placeRelative(0, 0) }
  }
}

@Composable
private fun WeatherContent(state: WeatherBadgeState, withText: Boolean) {
  if (state == WeatherBadgeState.Loading) {
    Box(modifier = Modifier.size(WeatherIconSize), contentAlignment = Alignment.Center) {
      CircularProgressIndicator(modifier = Modifier.size(LoadingSize), strokeWidth = 2.dp)
    }
    return
  }
  val available = state as? WeatherBadgeState.Available
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(
      painterResource(available?.let { iconOf(it.condition) } ?: R.drawable.ic_help),
      contentDescription = null,
      modifier = Modifier.size(WeatherIconSize),
      tint = available?.let { colorOf(it.condition) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (withText) {
      Spacer(modifier = Modifier.width(PathlySpacing.xs))
      Text(
        text = available?.numbers?.invoke(PathlyTheme.weatherColors) ?: AnnotatedString(UNAVAILABLE_TEXT),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

/** 天気の出典（CC BY 4.0 の表示。押すと Open-Meteo のページを開く）。 */
@Composable
internal fun WeatherCredit(testTag: String, modifier: Modifier = Modifier) {
  val uriHandler = LocalUriHandler.current
  Text(
    text = "天気: Open-Meteo.com",
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = modifier
      .clip(MaterialTheme.shapes.small)
      .clickable(onClickLabel = "Open-Meteo のページを開く") {
        // 開けるアプリが無い端末では openUri が例外を投げる。何もしない。
        runCatching { uriHandler.openUri("https://open-meteo.com/") }
      }
      .padding(vertical = PathlySpacing.xs)
      .testTag(testTag),
  )
}
