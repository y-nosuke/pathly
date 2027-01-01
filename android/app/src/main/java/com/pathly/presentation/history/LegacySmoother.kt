package com.pathly.presentation.history

import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSegments

/**
 * #493 より前の補正（150m/s 超の除外と、前後 5 点の精度の重み付き平均）。開発版の「調整」で新しい補正と地図で見比べる間だけ置く。
 * **PR を出す前に消す。**
 */
internal fun legacySmooth(points: List<GpsPoint>): List<GpsPoint> = TrackSegments.split(points).flatMap { segment ->
  if (segment.size < 3) return@flatMap segment
  val kept = mutableListOf<GpsPoint>()
  for (point in segment) {
    val last = kept.lastOrNull()
    val seconds = if (last == null) 0.0 else (point.timestamp.time - last.timestamp.time) / 1000.0
    if (last != null && seconds > 0 && Geo.distanceMeters(last, point) / seconds > 150.0) continue
    kept.add(point)
  }
  if (kept.size < 5) return@flatMap kept
  kept.mapIndexed { index, point ->
    if (index < 2 || index >= kept.size - 2) return@mapIndexed point
    var sum = 0.0
    var latitude = 0.0
    var longitude = 0.0
    for (j in index - 2..index + 2) {
      val accuracy = kept[j].accuracy.toDouble()
      val weight = 1.0 / (accuracy * accuracy + 1.0)
      sum += weight
      latitude += weight * kept[j].latitude
      longitude += weight * kept[j].longitude
    }
    point.copy(latitude = latitude / sum, longitude = longitude / sum)
  }
}
