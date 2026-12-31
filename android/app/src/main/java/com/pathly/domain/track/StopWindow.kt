package com.pathly.domain.track

import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GpsPoint
import java.util.Date
import kotlin.math.cos

/** 手で足す立ち寄りの時刻の推定で、指した地点の「近く」とみなす軌跡の点の半径。 */
const val STOP_WINDOW_RADIUS_METERS = 60.0

/**
 * 軌跡の点が 2 つ未満で区間を選べないときの、手で足す立ち寄りの到着・出発。指した地点の近くの点の最初と最後の時刻。
 * 近くに点が無ければ、最寄りの点の時刻（2 つ以上あるときは [nearestPointIndex] と [defaultDepartureIndex] を使う）。点が 1 つも無ければ、今の時刻。
 */
fun deriveStopWindow(points: List<GpsPoint>, lat: Double, lng: Double): Pair<Date, Date> {
  if (points.isEmpty()) return Date() to Date()
  val near = points.filter { Geo.distanceMeters(it.latitude, it.longitude, lat, lng) <= STOP_WINDOW_RADIUS_METERS }
  if (near.isNotEmpty()) {
    val times = near.map { it.timestamp }
    return times.min() to times.max()
  }
  val nearest = points.minBy { Geo.distanceMeters(it.latitude, it.longitude, lat, lng) }
  return nearest.timestamp to nearest.timestamp
}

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
