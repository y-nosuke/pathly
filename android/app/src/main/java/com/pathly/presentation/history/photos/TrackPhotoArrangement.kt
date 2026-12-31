package com.pathly.presentation.history.photos

import com.pathly.domain.query.StopView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.track.OriginalState
import com.pathly.domain.track.PhotoArea
import com.pathly.domain.track.PhotoPlace
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 画面に出す写真 1 枚。[path] は縮小版のファイル（画像が無ければ null）。[original] は原本を送ったか。
 * [area]・[position] は撮影日時のない写真（[takenAt] が null）を置いた区画と順番。
 */
data class PhotoItem(
  val id: Uuid,
  val stopId: Uuid?,
  val takenAt: Instant?,
  val path: String?,
  val original: OriginalState = OriginalState.NONE,
  val contentHash: String = "",
  val area: PhotoArea? = null,
  val position: Int = 0,
  val beforePhotoId: Uuid? = null,
  val location: Coordinate? = null,
)

/**
 * 撮影日時のない写真が、一覧のどの区画に出るか。null は「撮影日時なし」の欄（置いていない・置いた立ち寄りが一覧に無い）。
 */
fun displayedPlace(photo: PhotoItem, stops: List<StopView>): PhotoPlace? {
  val area = photo.area ?: return null
  val needsStop = area == PhotoArea.AT_STOP || area == PhotoArea.AFTER_STOP
  if (needsStop && stops.none { it.id == photo.stopId }) return null
  return PhotoPlace(area, photo.stopId.takeIf { needsStop })
}

/**
 * 立ち寄りの一覧のどこに写真を並べるか（→ docs/specs/photos.md の「経路詳細での見え方」）。
 *
 * @param atStop 立ち寄りの行の下に並べる写真。
 * @param beforeStart 記録の開始より前の写真。
 * @param afterEnd 記録の終了より後の写真。
 * @param between 行と行の間に並べる写真。キーは「何番目の行の前か」で、行の数と同じキーは最後の行の後。
 * @param undated 「撮影日時なし」の欄に並べる写真。
 */
data class PhotoArrangement(
  val atStop: Map<Uuid, List<PhotoItem>> = emptyMap(),
  val between: Map<Int, List<PhotoItem>> = emptyMap(),
  val beforeStart: List<PhotoItem> = emptyList(),
  val afterEnd: List<PhotoItem> = emptyList(),
  val undated: List<PhotoItem> = emptyList(),
) {
  /** 区画 [place]（null は「撮影日時なし」の欄）に並んでいる写真。[stops] は [arrangePhotos] に渡したもの。 */
  fun at(place: PhotoPlace?, stops: List<StopView>): List<PhotoItem> = when (place?.area) {
    null -> undated
    PhotoArea.BEFORE_START -> beforeStart
    PhotoArea.BEFORE_STOPS -> between[0].orEmpty()
    PhotoArea.AT_STOP -> atStop[place.stopId].orEmpty()
    PhotoArea.AFTER_STOP -> between[stops.indexOfFirst { it.id == place.stopId } + 1].orEmpty()
    PhotoArea.AFTER_END -> afterEnd
  }

  fun find(id: Uuid): PhotoItem? = (beforeStart + afterEnd + undated + atStop.values.flatten() + between.values.flatten()).firstOrNull { it.id == id }

  /** 画面に並ぶ順（拡大表示で左右に送る順）。[stops] は [arrangePhotos] に渡したもの。 */
  fun inDisplayOrder(stops: List<StopView>): List<PhotoItem> = buildList {
    addAll(beforeStart)
    stops.forEachIndexed { index, stop ->
      addAll(between[index].orEmpty())
      addAll(atStop[stop.id].orEmpty())
    }
    addAll(between[stops.size].orEmpty())
    addAll(afterEnd)
    addAll(undated)
  }
}

/**
 * [stops]（到着の順）に [photos] を割り付ける。指定した立ち寄りが一覧に無ければ、撮影日時で並べる。
 * 撮影日時のない写真は、置いた区画の撮影日時のある写真の後ろに、置いた順で並べる。
 * [start]・[end] は記録の開始と終了（記録中は [end] が null）。
 */
fun arrangePhotos(stops: List<StopView>, photos: List<PhotoItem>, start: Instant, end: Instant?): PhotoArrangement {
  val atStop = mutableMapOf<Uuid, MutableList<PhotoItem>>()
  val between = mutableMapOf<Int, MutableList<PhotoItem>>()
  val beforeStart = mutableListOf<PhotoItem>()
  val afterEnd = mutableListOf<PhotoItem>()
  val ids = stops.mapTo(HashSet()) { it.id }
  val (dated, undated) = photos.partition { it.takenAt != null }
  dated.sortedBy { it.takenAt }.forEach { photo ->
    val takenAt = checkNotNull(photo.takenAt)
    val stopId = photo.stopId?.takeIf { it in ids }
      ?: stops.firstOrNull { takenAt >= it.arrivalTime.toInstant() && takenAt <= it.departureTime.toInstant() }?.id
    if (stopId != null) {
      atStop.getOrPut(stopId) { mutableListOf() }.add(photo)
    } else if (takenAt < start) {
      beforeStart.add(photo)
    } else if (end != null && takenAt > end) {
      afterEnd.add(photo)
    } else {
      val next = stops.indexOfFirst { it.arrivalTime.toInstant() > takenAt }
      between.getOrPut(if (next < 0) stops.size else next) { mutableListOf() }.add(photo)
    }
  }
  val unplaced = mutableListOf<PhotoItem>()
  undated.sortedWith(compareBy<PhotoItem> { it.position }.thenBy { it.id }).forEach { photo ->
    val place = displayedPlace(photo, stops)
    val list = when (place?.area) {
      null -> unplaced
      PhotoArea.BEFORE_START -> beforeStart
      PhotoArea.BEFORE_STOPS -> between.getOrPut(0) { mutableListOf() }
      PhotoArea.AT_STOP -> atStop.getOrPut(checkNotNull(place.stopId)) { mutableListOf() }
      PhotoArea.AFTER_STOP -> between.getOrPut(stops.indexOfFirst { it.id == place.stopId } + 1) { mutableListOf() }
      PhotoArea.AFTER_END -> afterEnd
    }
    list.add(photo)
  }
  return PhotoArrangement(
    atStop.mapValues { anchored(it.value) },
    between.mapValues { anchored(it.value) },
    anchored(beforeStart),
    anchored(afterEnd),
    unplaced,
  )
}

// 区画の中で、撮影日時のない写真を目印の写真の前へ。目印が無い・同じ区画に無い写真は末尾（[photos] は置いた順）。
private fun anchored(photos: List<PhotoItem>): List<PhotoItem> {
  val (dated, undated) = photos.partition { it.takenAt != null }
  val datedIds = dated.mapTo(HashSet()) { it.id }
  val byAnchor = undated.groupBy { photo -> photo.beforePhotoId?.takeIf { it in datedIds } }
  return dated.flatMap { byAnchor[it.id].orEmpty() + it } + byAnchor[null].orEmpty()
}

/** 写真を差し込んだ結果。[beforePhotoId] は後ろに来る撮影日時のある写真、[order] はその区画の撮影日時のない写真の並び。 */
data class PhotoInsertion(val beforePhotoId: Uuid?, val order: List<Uuid>)

/**
 * 区画の並び [section] の [insertBefore] の前（null・見つからなければ末尾）へ [moving] を差し込む。並びが変わらなければ null。
 */
fun planInsertion(section: List<PhotoItem>, moving: List<Uuid>, insertBefore: Uuid?): PhotoInsertion? {
  val rest = section.filterNot { it.id in moving }
  val index = rest.indexOfFirst { it.id == insertBefore }.takeIf { it >= 0 } ?: rest.size
  val ids = rest.map { it.id }.toMutableList().apply { addAll(index, moving) }
  if (ids == section.map { it.id }) return null
  val datedIds = rest.filter { it.takenAt != null }.mapTo(HashSet()) { it.id }
  return PhotoInsertion(
    beforePhotoId = rest.drop(index).firstOrNull { it.takenAt != null }?.id,
    order = ids.filterNot { it in datedIds },
  )
}
