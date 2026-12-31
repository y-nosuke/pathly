package com.pathly.presentation.history.photos

import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopView
import com.pathly.domain.track.PhotoArea
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

/** 写真を立ち寄りの行と行の間へ割り付ける。→ docs/specs/photos.md の「経路詳細での見え方」 */
class TrackPhotoArrangementTest {

  // 100〜200 と 400〜500 の 2 つの立ち寄り。
  private val stops = listOf(stop(1, 100, 200), stop(2, 400, 500))

  private fun stop(id: Long, arrival: Long, departure: Long) = StopView(
    uuid(id),
    PlaceView(uuid(id), "場所$id", 35.0, 135.0, null, null, null, null, null, Date(0), Date(0)),
    uuid(100),
    Date(arrival * 1000),
    Date(departure * 1000),
  )

  private fun photo(id: Long, at: Long, stopId: Uuid? = null) = PhotoItem(uuid(id), stopId, Instant.ofEpochSecond(at), null)

  @Test
  fun withoutAssignment_placedByTakenTime() {
    val before = photo(1, 50)
    val during = photo(2, 100)
    val between = photo(3, 300)
    val after = photo(4, 600)

    val result = arrange(stops, listOf(after, between, during, before))

    assertEquals(mapOf(uuid(1) to listOf(during)), result.atStop)
    assertEquals(mapOf(0 to listOf(before), 1 to listOf(between), 2 to listOf(after)), result.between)
    assertEquals(listOf(before, during, between, after), result.inDisplayOrder(stops))
  }

  @Test
  fun assignedStop_winsOverTakenTime_andSameStopIsOrderedByTime() {
    val assigned = photo(1, 50, stopId = uuid(2))
    val during = photo(2, 450)

    val result = arrange(stops, listOf(during, assigned))

    assertEquals(mapOf(uuid(2) to listOf(assigned, during)), result.atStop)
    assertEquals(emptyMap<Int, List<PhotoItem>>(), result.between)
  }

  @Test
  fun assignedStopNotInList_fallsBackToTakenTime() {
    val orphan = photo(1, 150, stopId = uuid(9))

    assertEquals(mapOf(uuid(1) to listOf(orphan)), arrange(stops, listOf(orphan)).atStop)
  }

  @Test
  fun noStops_allPhotosAreAfterTheLastRow() {
    val one = photo(1, 10)

    val result = arrange(emptyList(), listOf(one))

    assertEquals(mapOf(0 to listOf(one)), result.between)
    assertEquals(listOf(one), result.inDisplayOrder(emptyList()))
  }

  @Test
  fun outsideRecordTime_goesBeforeStartOrAfterEnd_unlessAssigned() {
    val early = PhotoItem(uuid(21), null, Instant.EPOCH.minusSeconds(100_000), null)
    val late = PhotoItem(uuid(22), null, Instant.EPOCH.plusSeconds(100_000), null)
    val assigned = PhotoItem(uuid(23), uuid(1), Instant.EPOCH.plusSeconds(200_000), null)

    val result = arrange(stops, listOf(late, assigned, early))

    assertEquals(listOf(early), result.beforeStart)
    assertEquals(listOf(late), result.afterEnd)
    assertEquals(listOf(assigned), result.atStop[uuid(1)])
    assertEquals(listOf(early, assigned, late), result.inDisplayOrder(stops))
  }

  private fun undated(id: Long, area: PhotoArea? = null, stopId: Uuid? = null, position: Int = 0) = PhotoItem(uuid(id), stopId, null, null, area = area, position = position)

  @Test
  fun unknownTime_goesToItsArea_afterDatedPhotos_inPlacedOrder() {
    val dated = photo(1, 150)
    val second = undated(2, PhotoArea.AT_STOP, uuid(1), position = 2)
    val first = undated(3, PhotoArea.AT_STOP, uuid(1), position = 1)
    val beforeStart = undated(4, PhotoArea.BEFORE_START)
    val beforeStops = undated(5, PhotoArea.BEFORE_STOPS)
    val between = undated(6, PhotoArea.AFTER_STOP, uuid(1))
    val last = undated(7, PhotoArea.AFTER_STOP, uuid(2))
    val afterEnd = undated(8, PhotoArea.AFTER_END)
    val unplaced = undated(9)

    val result = arrange(stops, listOf(unplaced, afterEnd, last, between, beforeStops, beforeStart, second, first, dated))

    assertEquals(mapOf(uuid(1) to listOf(dated, first, second)), result.atStop)
    assertEquals(mapOf(0 to listOf(beforeStops), 1 to listOf(between), 2 to listOf(last)), result.between)
    assertEquals(listOf(beforeStart), result.beforeStart)
    assertEquals(listOf(afterEnd), result.afterEnd)
    assertEquals(listOf(unplaced), result.undated)
    assertEquals(listOf(beforeStart, beforeStops, dated, first, second, between, last, afterEnd, unplaced), result.inDisplayOrder(stops))
  }

  @Test
  fun unknownTime_placedOnStopNotInList_isUnplaced() {
    val atStop = undated(1, PhotoArea.AT_STOP, uuid(9))
    val afterStop = undated(2, PhotoArea.AFTER_STOP, uuid(9), position = 1)

    assertEquals(listOf(atStop, afterStop), arrange(stops, listOf(atStop, afterStop)).undated)
  }

  @Test
  fun placeOptions_followTheListOrder() {
    assertEquals(
      listOf("撮影日時なし（一番下の欄）", "開始前", "1 の前（移動中）", "1. 場所1", "1 と 2 の間（移動中）", "2. 場所2", "2 の後（移動中）", "終了後"),
      photoPlaceOptions(stops).map { it.second },
    )
    assertEquals(listOf("撮影日時なし（一番下の欄）", "開始前", "記録の時間内", "終了後"), photoPlaceOptions(emptyList()).map { it.second })
  }

  /** 記録の時間は、写真の並びの確認に使う時刻をすべて含むようにする。 */
  private fun arrange(stops: List<StopView>, photos: List<PhotoItem>) = arrangePhotos(stops, photos, Instant.EPOCH.minusSeconds(50_000), Instant.EPOCH.plusSeconds(50_000))
}
