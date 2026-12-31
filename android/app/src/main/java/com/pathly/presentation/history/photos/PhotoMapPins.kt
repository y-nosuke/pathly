package com.pathly.presentation.history.photos

import com.pathly.domain.query.StopView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GpsPoint
import com.pathly.presentation.common.groupByScreenDistance
import java.time.Instant
import kotlin.math.abs
import kotlin.uuid.Uuid

// 経路詳細の地図に写真を出す位置と、近い写真のまとめ方（→ docs/specs/photos.md の「地図での見え方」）。

/** 地図に出せる写真 1 枚の位置。[atStop] は立ち寄りの位置に出すもの（印を立ち寄りのピンの上に逃がす）。 */
data class PhotoMapPoint(val photo: PhotoItem, val position: Coordinate, val atStop: Boolean)

/** 地図の印 1 つ。[photos] は一覧の並びの順（押すと先頭から拡大表示する）。 */
data class PhotoMapPin(val photos: List<PhotoItem>, val position: Coordinate, val atStop: Boolean) {
  val first: PhotoItem get() = photos.first()

  /** 印の絵にする写真（画像のある先頭の 1 枚）。 */
  val coverPath: String? get() = photos.firstNotNullOfOrNull { it.path }

  val id: List<Uuid> get() = photos.map { it.id }
}

/**
 * 写真を地図のどこに出すか。並んでいる立ち寄りの位置 → 写真の位置情報 → 撮影日時にいた経路の上の点、の順に使えるものを使う。
 * どれも無い写真は入らない。並びは一覧の並び。
 *
 * [points] は時刻の順の経路の点。[start]・[end] は記録の開始と終了（記録中は [end] が null）。
 */
fun photoMapPoints(
  arrangement: PhotoArrangement,
  stops: List<StopView>,
  points: List<GpsPoint>,
  start: Instant,
  end: Instant?,
): List<PhotoMapPoint> {
  val stopOfPhoto = buildMap {
    stops.forEach { stop -> arrangement.atStop[stop.id].orEmpty().forEach { put(it.id, stop) } }
  }
  return arrangement.inDisplayOrder(stops).mapNotNull { photo ->
    val stop = stopOfPhoto[photo.id]
    if (stop != null) {
      PhotoMapPoint(photo, Coordinate(stop.place.latitude, stop.place.longitude), atStop = true)
    } else {
      val position = photo.location ?: photo.takenAt?.let { positionAt(points, it, start, end) }
      position?.let { PhotoMapPoint(photo, it, atStop = false) }
    }
  }
}

/** 記録の時間の中の [time] に、時刻がいちばん近い経路の点。時間の外なら null（そのときどこにいたかは分からない）。 */
private fun positionAt(points: List<GpsPoint>, time: Instant, start: Instant, end: Instant?): Coordinate? {
  if (points.isEmpty() || time < start || (end != null && time > end)) return null
  val millis = time.toEpochMilli()
  val found = points.binarySearchBy(millis) { it.timestamp.time }
  val index = if (found >= 0) {
    found
  } else {
    val after = -found - 1
    listOf(after - 1, after).filter { it in points.indices }.minBy { abs(points[it].timestamp.time - millis) }
  }
  return points[index].let { Coordinate(it.latitude, it.longitude) }
}

/** 画面の上でこれより近い写真は 1 つの印にする（dp）。印の一辺と同じくらい。 */
private const val PHOTO_CLUSTER_RADIUS_DP = 48.0

/**
 * [zoom] での画面上の距離でまとめる。印の位置は、立ち寄りの写真があればその立ち寄り、無ければ先頭の写真の位置。
 * 同じ所の写真（同じ立ち寄り）はどこまで寄っても 1 つのまま。
 */
fun photoMapPins(points: List<PhotoMapPoint>, zoom: Float): List<PhotoMapPin> = groupByScreenDistance(points, zoom, PHOTO_CLUSTER_RADIUS_DP) { it.position }.map { group ->
  val anchor = group.firstOrNull { it.atStop } ?: group.first()
  PhotoMapPin(group.map { it.photo }, anchor.position, anchor.atStop)
}

/**
 * 写真の印が入るように範囲を合わせるときの余白（px）。[wanted] まで広げるが、地図の見えている部分（[width]×[height]）が
 * 狭いときは短い辺の 3 分の 1 までにする（余白が地図より大きいと範囲を合わせられない）。[base] は下回らない。
 */
fun photoFitPaddingPx(base: Int, wanted: Int, width: Int, height: Int): Int = maxOf(base, minOf(wanted, minOf(width, height) / 3))
