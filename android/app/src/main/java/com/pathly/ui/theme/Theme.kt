package com.pathly.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Pathly のテーマ。色・文字・角丸のトークンを Material 3 Expressive のテーマに入れる（→ adr/0040）。動きは Expressive の
 * 既定（ばねの動き）を全体にかける（→ adr/0041）。部品は `MaterialTheme` から値を取る（Expressive のテーマもその中身を差し替える）。
 *
 * @param dynamicColor 壁紙の色（ダイナミックカラー）を使うか。既定は使わず Pathly の色にする。
 *   設定の「壁紙の色を使う」で切り替える。使っても地図の色（[PathlyMapColors]）は変わらない。
 */
@Composable
fun PathlyAndroidTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme = when {
    // minSdk 34 なので、ダイナミックカラー（Android 12+）は常に使える。
    dynamicColor -> {
      val context = LocalContext.current
      if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }

    darkTheme -> PathlyDarkColorScheme

    else -> PathlyLightColorScheme
  }

  val statusColors = if (darkTheme) PathlyDarkStatusColors else PathlyLightStatusColors
  val diffColors = if (darkTheme) PathlyDarkDiffColors else PathlyLightDiffColors

  val weatherColors = if (darkTheme) PathlyDarkWeatherColors else PathlyLightWeatherColors

  CompositionLocalProvider(
    LocalPathlyStatusColors provides statusColors,
    LocalPathlyDiffColors provides diffColors,
    LocalPathlyWeatherColors provides weatherColors,
  ) {
    MaterialExpressiveTheme(
      colorScheme = colorScheme,
      motionScheme = MotionScheme.expressive(),
      typography = Typography,
      shapes = PathlyMaterialShapes,
      content = content,
    )
  }
}

private val LocalPathlyStatusColors = staticCompositionLocalOf { PathlyLightStatusColors }
private val LocalPathlyDiffColors = staticCompositionLocalOf { PathlyLightDiffColors }

private val LocalPathlyWeatherColors = staticCompositionLocalOf { PathlyLightWeatherColors }

/** MaterialTheme に無い Pathly のトークンの入口。 */
object PathlyTheme {
  /** 状態の色（行った・動いている）。 */
  val statusColors: PathlyStatusColors
    @Composable
    @ReadOnlyComposable
    get() = LocalPathlyStatusColors.current

  /** 計画の版の違いの色（足した・外した・変えた）。 */
  val diffColors: PathlyDiffColors
    @Composable
    @ReadOnlyComposable
    get() = LocalPathlyDiffColors.current

  /** 天気予報の色（晴れ・雨・雪・雷・最高気温・最低気温）。 */
  val weatherColors: PathlyWeatherColors
    @Composable
    @ReadOnlyComposable
    get() = LocalPathlyWeatherColors.current
}
