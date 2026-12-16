package com.pathly.domain.recording

import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSegments

/**
 * GPS軌跡から立ち寄り場所を検出する（非破壊・計算）。
 *
 * 連続する点が [radiusMeters] の範囲にとどまり続け、その滞在時間が
 * [minDurationMs] 以上になったら1つの立ち寄りとみなす。ノイズの影響を減らすため、
 * 補正後の点列（`TrackView.smoothedPoints`）に対して適用することを想定している。
 * 検出結果を使うのは記録中の集約 `Recording`（記録中）と再解析の候補（`DetectMissingStopsUseCase`。何も書かない）、
 * 名前を引くのは `ResolvePlaceNameUseCase`（docs/designs/stops.md）。
 *
 * しきい値は実データを見ながら調整する。
 */
object StopDetector {

  /** 立ち寄りとみなす範囲の半径。単位: メートル。 */
  const val RADIUS_METERS = 50.0

  /** 立ち寄りとみなす最小滞在時間。単位: ミリ秒（3分）。 */
  const val MIN_DURATION_MS = 3 * 60 * 1000L

  /**
   * 立ち寄りを検出する。**途切れた区間はまたがない**（→ adr/0022）。
   *
   * 滞在時間は2点の時刻の差で測るので、またぐと「取れていなかった時間」まで滞在に数えてしまう。
   * アプリが止まっていた間に出掛けて同じ場所に戻ると、その往復がまるごと1回の長い滞在になる。
   * 欠落の向こう側で何をしていたかは分からないのだから、区間ごとに検出して繋がない。
   */
  fun detect(
    points: List<GpsPoint>,
    radiusMeters: Double = RADIUS_METERS,
    minDurationMs: Long = MIN_DURATION_MS,
  ): List<DetectedStop> = TrackSegments.split(points).flatMap { segment ->
    detectWithinSegment(segment, radiusMeters, minDurationMs)
  }

  /** 途切れていない1区間の中から検出する。 */
  private fun detectWithinSegment(
    points: List<GpsPoint>,
    radiusMeters: Double,
    minDurationMs: Long,
  ): List<DetectedStop> {
    if (points.size < 2) return emptyList()

    val stops = mutableListOf<DetectedStop>()
    var i = 0
    while (i < points.size) {
      // points[i] を起点にクラスタを伸ばす。重心から radius 以内の間だけ広げる。
      var sumLat = points[i].latitude
      var sumLon = points[i].longitude
      var count = 1
      var j = i + 1
      while (j < points.size) {
        val centroidLat = sumLat / count
        val centroidLon = sumLon / count
        if (Geo.distanceMeters(centroidLat, centroidLon, points[j].latitude, points[j].longitude) <= radiusMeters) {
          sumLat += points[j].latitude
          sumLon += points[j].longitude
          count++
          j++
        } else {
          break
        }
      }

      val duration = points[j - 1].timestamp.time - points[i].timestamp.time
      if (count >= 2 && duration >= minDurationMs) {
        stops.add(
          DetectedStop(
            latitude = sumLat / count,
            longitude = sumLon / count,
            arrivalTime = points[i].timestamp,
            departureTime = points[j - 1].timestamp,
            pointCount = count,
          ),
        )
        i = j // クラスタの先へ飛ぶ
      } else {
        i++
      }
    }
    return stops
  }
}
