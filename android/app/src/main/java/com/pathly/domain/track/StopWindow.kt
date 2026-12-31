package com.pathly.domain.track

import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GpsPoint
import java.util.Date

/** 手で足す立ち寄りの時刻の推定で、指した地点の「近く」とみなす軌跡の点の半径。 */
const val STOP_WINDOW_RADIUS_METERS = 60.0

/**
 * 手で足す立ち寄りの到着・出発を、指した地点の近くの軌跡の点から推定する（最初と最後の時刻）。
 * 近くに点が無ければ、最寄りの点の時刻。点が 1 つも無ければ、今の時刻。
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
