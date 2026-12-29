package com.pathly.presentation.history.photos

import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopView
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

    val result = arrangePhotos(stops, listOf(after, between, during, before))

    assertEquals(mapOf(uuid(1) to listOf(during)), result.atStop)
    assertEquals(mapOf(0 to listOf(before), 1 to listOf(between), 2 to listOf(after)), result.between)
    assertEquals(listOf(before, during, between, after), result.inDisplayOrder(stops))
  }

  @Test
  fun assignedStop_winsOverTakenTime_andSameStopIsOrderedByTime() {
    val assigned = photo(1, 50, stopId = uuid(2))
    val during = photo(2, 450)

    val result = arrangePhotos(stops, listOf(during, assigned))

    assertEquals(mapOf(uuid(2) to listOf(assigned, during)), result.atStop)
    assertEquals(emptyMap<Int, List<PhotoItem>>(), result.between)
  }

  @Test
  fun assignedStopNotInList_fallsBackToTakenTime() {
    val orphan = photo(1, 150, stopId = uuid(9))

    assertEquals(mapOf(uuid(1) to listOf(orphan)), arrangePhotos(stops, listOf(orphan)).atStop)
  }

  @Test
  fun noStops_allPhotosAreAfterTheLastRow() {
    val one = photo(1, 10)

    val result = arrangePhotos(emptyList(), listOf(one))

    assertEquals(mapOf(0 to listOf(one)), result.between)
    assertEquals(listOf(one), result.inDisplayOrder(emptyList()))
  }
}
