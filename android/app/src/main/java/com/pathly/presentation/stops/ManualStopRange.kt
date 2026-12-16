package com.pathly.presentation.stops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GpsPoint
import com.pathly.presentation.common.formatStay
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.util.Date
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/** 手動追加の既定の滞在時間（この幅ぶん出発を後ろに置く）。 */
const val DEFAULT_MANUAL_STAY_MILLIS = 3 * 60 * 1000L

/** 指定座標に最も近い軌跡点のインデックス（経度は緯度で補正した簡易距離）。 */
fun nearestPointIndex(points: List<GpsPoint>, lat: Double, lng: Double): Int {
  if (points.isEmpty()) return 0
  var best = 0
  var bestD = Double.MAX_VALUE
  points.forEachIndexed { i, p ->
    val dLat = p.latitude - lat
    val dLng = (p.longitude - lng) * cos(Math.toRadians(lat))
    val d = dLat * dLat + dLng * dLng
    if (d < bestD) {
      bestD = d
      best = i
    }
  }
  return best
}

/**
 * 指定時刻に最も近い軌跡点のインデックス。保存済みの立ち寄りの到着・出発を、
 * 期間編集のスライダー（点のインデックス）に対応づけるのに使う。
 */
fun nearestIndexByTime(points: List<GpsPoint>, time: Date): Int {
  if (points.isEmpty()) return 0
  var best = 0
  var bestDiff = Long.MAX_VALUE
  points.forEachIndexed { i, p ->
    val diff = abs(p.timestamp.time - time.time)
    if (diff < bestDiff) {
      bestDiff = diff
      best = i
    }
  }
  return best
}

/** 到着インデックスから、既定の滞在時間ぶん後ろの出発インデックスを求める。 */
fun defaultDepartureIndex(points: List<GpsPoint>, arrivalIdx: Int): Int {
  if (points.isEmpty()) return arrivalIdx
  val arrivalMillis = points[arrivalIdx].timestamp.time
  var idx = arrivalIdx
  while (idx + 1 < points.size && points[idx + 1].timestamp.time - arrivalMillis < DEFAULT_MANUAL_STAY_MILLIS) {
    idx++
  }
  return idx
}

/**
 * 手動追加の滞在区間（到着〜出発）を軌跡点のインデックスで調整するUI。スライダーで大まかに、
 * ＋/− で1点ずつ微調整する。記録画面・履歴詳細の手動追加で共用する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StopRangeEditor(
  arrivalTime: Date,
  departureTime: Date,
  arrivalIdx: Int,
  departureIdx: Int,
  lastIdx: Int,
  onRangeChange: (start: Int, end: Int) -> Unit,
  modifier: Modifier = Modifier,
  // 到着だけを直す（立ち寄り中。出発は離れたときに決まるので、末尾に固定して出さない）。
  arrivalOnly: Boolean = false,
) {
  val durationMinutes = ((departureTime.time - arrivalTime.time) / 1000 / 60).toInt()
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(PathlySpacing.md)) {
    Text(
      text = "${formatStay(durationMinutes)}（青いハイライトが滞在区間）",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = "スライダーで大まかに、＋/− で1点ずつ微調整できます。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (arrivalOnly) {
      // 滞在はつまみ（到着）から右端（いま）まで。Slider は既定で左側を濃く塗るので、色を入れ替えて滞在の側を濃くする
      // （範囲のスライダーの濃い区間・地図の青いハイライトと向きをそろえる）。
      val colors = SliderDefaults.colors()
      Slider(
        value = arrivalIdx.toFloat(),
        onValueChange = { value -> onRangeChange(value.roundToInt().coerceIn(0, departureIdx), departureIdx) },
        valueRange = 0f..lastIdx.toFloat(),
        colors = SliderDefaults.colors(
          activeTrackColor = colors.inactiveTrackColor,
          inactiveTrackColor = colors.activeTrackColor,
          activeTickColor = colors.inactiveTickColor,
          inactiveTickColor = colors.activeTickColor,
        ),
      )
    } else {
      RangeSlider(
        value = arrivalIdx.toFloat()..departureIdx.toFloat(),
        onValueChange = { range ->
          val start = range.start.roundToInt().coerceIn(0, lastIdx)
          val end = range.endInclusive.roundToInt().coerceIn(start, lastIdx)
          onRangeChange(start, end)
        },
        valueRange = 0f..lastIdx.toFloat(),
      )
    }
    // 微調整（1点ずつ）。到着は出発を超えられず、出発は到着を下回れない。
    StepperRow(
      label = "到着",
      time = arrivalTime,
      minusEnabled = arrivalIdx > 0,
      plusEnabled = arrivalIdx < departureIdx,
      onMinus = { onRangeChange((arrivalIdx - 1).coerceAtLeast(0), departureIdx) },
      onPlus = { onRangeChange((arrivalIdx + 1).coerceAtMost(departureIdx), departureIdx) },
    )
    if (arrivalOnly) {
      Text(
        text = "出発は、その場を離れたときに決まります。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      return@Column
    }
    StepperRow(
      label = "出発",
      time = departureTime,
      minusEnabled = departureIdx > arrivalIdx,
      plusEnabled = departureIdx < lastIdx,
      onMinus = { onRangeChange(arrivalIdx, (departureIdx - 1).coerceAtLeast(arrivalIdx)) },
      onPlus = { onRangeChange(arrivalIdx, (departureIdx + 1).coerceAtMost(lastIdx)) },
    )
  }
}

/** 到着／出発を1点ずつ微調整する行（時刻表示＋ −/＋）。 */
@Composable
private fun StepperRow(
  label: String,
  time: Date,
  minusEnabled: Boolean,
  plusEnabled: Boolean,
  onMinus: () -> Unit,
  onPlus: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = DateFormatters.shortTime(time),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Medium,
      modifier = Modifier.padding(start = PathlySpacing.md),
    )
    Spacer(modifier = Modifier.weight(1f))
    OutlinedButton(
      onClick = onMinus,
      enabled = minusEnabled,
      shape = CircleShape,
      contentPadding = PaddingValues(0.dp),
      modifier = Modifier.size(40.dp),
    ) { Text("−", style = MaterialTheme.typography.titleLarge) }
    Spacer(modifier = Modifier.width(PathlySpacing.sm))
    OutlinedButton(
      onClick = onPlus,
      enabled = plusEnabled,
      shape = CircleShape,
      contentPadding = PaddingValues(0.dp),
      modifier = Modifier.size(40.dp),
    ) { Text("＋", style = MaterialTheme.typography.titleLarge) }
  }
}

/** 手動追加の到着/出発を、指した地点の近傍の軌跡点から推定する（両端の時刻）。近傍が無ければ最寄り点。 */
fun deriveStopWindow(points: List<GpsPoint>, lat: Double, lng: Double): Pair<Date, Date> {
  if (points.isEmpty()) return Date() to Date()
  val near = points.filter { Geo.distanceMeters(it.latitude, it.longitude, lat, lng) <= 60.0 }
  if (near.isNotEmpty()) {
    val times = near.map { it.timestamp }
    return times.min() to times.max()
  }
  val nearest = points.minByOrNull { Geo.distanceMeters(it.latitude, it.longitude, lat, lng) }!!
  return nearest.timestamp to nearest.timestamp
}
