package com.pathly.presentation.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.SmoothingParams
import com.pathly.domain.shared.TrackSmoother
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyShapes
import com.pathly.ui.theme.PathlySpacing
import kotlin.math.roundToInt

// 補正パラメータの調整パネル（デバッグビルドのみ）。生データと補正後を数値で見比べる。

@Composable
internal fun TuningSheet(
  track: TrackView,
  params: SmoothingParams,
  onParamsChange: (SmoothingParams) -> Unit,
  modifier: Modifier = Modifier,
) {
  val smoothed = remember(track, params) { TrackSmoother.smooth(track.points, params) }
  val rawKm = (TrackSmoother.totalDistanceMeters(track.points) / 1000.0 * 100).roundToInt() / 100.0
  val smKm = (TrackSmoother.totalDistanceMeters(smoothed) / 1000.0 * 100).roundToInt() / 100.0
  val rawTurn = TrackSmoother.totalTurningDegrees(track.points).roundToInt()
  val smTurn = TrackSmoother.totalTurningDegrees(smoothed).roundToInt()
  val legacy = remember(track) { legacySmooth(track.points) }
  val legacyKm = (TrackSmoother.totalDistanceMeters(legacy) / 1000.0 * 100).roundToInt() / 100.0

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = SheetContentHorizontalPadding)
      .padding(bottom = PathlySpacing.xl),
    verticalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
  ) {
    Text(
      text = "補正の調整（デバッグ）",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
    )
    Text(
      text = "距離: 生 ${rawKm}km → 以前 ${legacyKm}km → 補正 ${smKm}km",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = "曲がり角合計: 生 $rawTurn° → 補正 $smTurn°（小さいほど滑らか）",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Text(
      text = "線の色: 紫＝生、青＝以前の補正、橙＝新しい補正",
      style = MaterialTheme.typography.bodySmall,
    )
    ParamSlider(
      label = "速度の変わり方: ${params.accelerationMps2.toTenths()} m/s²（小さいほど滑らか）",
      value = params.accelerationMps2.toFloat(),
      valueRange = 0.2f..4f,
      onChange = { onParamsChange(params.copy(accelerationMps2 = it.toDouble().toTenths())) },
    )
    ParamSlider(
      label = "外れ値のしきい値: ${params.gateSigma.toTenths()} σ",
      value = params.gateSigma.toFloat(),
      valueRange = 2f..8f,
      onChange = { onParamsChange(params.copy(gateSigma = it.toDouble().toTenths())) },
    )

    Text(
      text = "ACCELERATION=${params.accelerationMps2.toTenths()}, GATE_SIGMA=${params.gateSigma.toTenths()}",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.primary,
    )
  }
}

private fun Double.toTenths(): Double = (this * 10).roundToInt() / 10.0

@Composable
internal fun ParamSlider(
  label: String,
  value: Float,
  valueRange: ClosedFloatingPointRange<Float>,
  onChange: (Float) -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
    )
    Slider(
      value = value,
      onValueChange = onChange,
      valueRange = valueRange,
    )
  }
}

/** 補正の調整のパネルの高さ。地図はこの分だけ下を空ける。 */
internal val TUNING_PANEL_HEIGHT = 360.dp

/** 補正の調整（デバッグ）のパネル。地図の上に固定高さで出す。 */
@Composable
internal fun BoxScope.TuningPanel(track: TrackView, state: TrackDetailScreenState) {
  Surface(
    modifier = Modifier
      .align(Alignment.BottomCenter)
      .fillMaxWidth()
      .height(TUNING_PANEL_HEIGHT),
    shape = PathlyShapes.sheetTop,
    color = MaterialTheme.colorScheme.surface,
    shadowElevation = PathlyElevation.sheet,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState()),
    ) {
      TuningSheet(
        track = track,
        params = state.tuningParams,
        onParamsChange = { state.tuningParams = it },
      )
    }
  }
}
