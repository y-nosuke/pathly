package com.pathly.presentation.history.photos

import com.pathly.domain.query.StopView
import com.pathly.domain.track.OriginalState
import java.time.Instant
import kotlin.uuid.Uuid

/** 画面に出す写真 1 枚。[path] は縮小版のファイル（画像が無ければ null）。[original] は原本を送ったか。 */
data class PhotoItem(
  val id: Uuid,
  val stopId: Uuid?,
  val takenAt: Instant,
  val path: String?,
  val original: OriginalState = OriginalState.NONE,
  val contentHash: String = "",
)

/**
 * 立ち寄りの一覧のどこに写真を並べるか（→ docs/specs/photos.md の「経路詳細での見え方」）。
 *
 * @param atStop 立ち寄りの行の下に並べる写真。
 * @param beforeStart 記録の開始より前の写真。
 * @param afterEnd 記録の終了より後の写真。
 * @param between 行と行の間に並べる写真。キーは「何番目の行の前か」で、行の数と同じキーは最後の行の後。
 */
data class PhotoArrangement(
  val atStop: Map<Uuid, List<PhotoItem>> = emptyMap(),
  val between: Map<Int, List<PhotoItem>> = emptyMap(),
  val beforeStart: List<PhotoItem> = emptyList(),
  val afterEnd: List<PhotoItem> = emptyList(),
) {
  /** 画面に並ぶ順（拡大表示で左右に送る順）。[stops] は [arrangePhotos] に渡したもの。 */
  fun inDisplayOrder(stops: List<StopView>): List<PhotoItem> = buildList {
    addAll(beforeStart)
    stops.forEachIndexed { index, stop ->
      addAll(between[index].orEmpty())
      addAll(atStop[stop.id].orEmpty())
    }
    addAll(between[stops.size].orEmpty())
    addAll(afterEnd)
  }
}

/**
 * [stops]（到着の順）に [photos] を割り付ける。指定した立ち寄りが一覧に無ければ、撮影日時で並べる。
 * [start]・[end] は記録の開始と終了（記録中は [end] が null）。
 */
fun arrangePhotos(stops: List<StopView>, photos: List<PhotoItem>, start: Instant, end: Instant?): PhotoArrangement {
  val atStop = mutableMapOf<Uuid, MutableList<PhotoItem>>()
  val between = mutableMapOf<Int, MutableList<PhotoItem>>()
  val beforeStart = mutableListOf<PhotoItem>()
  val afterEnd = mutableListOf<PhotoItem>()
  val ids = stops.mapTo(HashSet()) { it.id }
  photos.sortedBy { it.takenAt }.forEach { photo ->
    val stopId = photo.stopId?.takeIf { it in ids }
      ?: stops.firstOrNull { photo.takenAt >= it.arrivalTime.toInstant() && photo.takenAt <= it.departureTime.toInstant() }?.id
    if (stopId != null) {
      atStop.getOrPut(stopId) { mutableListOf() }.add(photo)
    } else if (photo.takenAt < start) {
      beforeStart.add(photo)
    } else if (end != null && photo.takenAt > end) {
      afterEnd.add(photo)
    } else {
      val next = stops.indexOfFirst { it.arrivalTime.toInstant() > photo.takenAt }
      between.getOrPut(if (next < 0) stops.size else next) { mutableListOf() }.add(photo)
    }
  }
  return PhotoArrangement(atStop, between, beforeStart, afterEnd)
}
