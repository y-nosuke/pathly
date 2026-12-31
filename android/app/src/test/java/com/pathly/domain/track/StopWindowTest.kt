package com.pathly.domain.track

import com.pathly.domain.shared.GpsPoint
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

/** 手で足す立ち寄りの到着・出発の推定。 */
class StopWindowTest {

  // 緯度 0.0001 度は約 11m。
  private fun point(latitude: Double, time: Long) = GpsPoint(
    id = time,
    trackId = uuid(1),
    latitude = latitude,
    longitude = 139.0,
    altitude = null,
    accuracy = 5f,
    speed = null,
    bearing = null,
    timestamp = Date(time),
    createdAt = Date(time),
  )

  @Test
  fun `近くに点がある_その最初と最後の時刻`() {
    val points = listOf(point(35.01, 1_000), point(35.0001, 2_000), point(35.0, 3_000), point(35.0002, 4_000), point(35.02, 5_000))

    assertEquals(Date(2_000) to Date(4_000), deriveStopWindow(points, 35.0, 139.0))
  }

  @Test
  fun `近くに点が無い_最寄りの点の時刻`() {
    val points = listOf(point(35.01, 1_000), point(35.002, 2_000), point(35.02, 3_000))

    assertEquals(Date(2_000) to Date(2_000), deriveStopWindow(points, 35.0, 139.0))
  }

  @Test
  fun `点が2つ以上_到着は指した地点に最も近い点`() {
    val points = listOf(point(35.002, 1_000), point(35.0001, 2_000), point(35.001, 3_000))

    assertEquals(1, nearestPointIndex(points, 35.0, 139.0))
  }

  @Test
  fun `出発は到着から3分たつ前の最後の点`() {
    val points = listOf(point(35.0, 0), point(35.0, 60_000), point(35.0, 179_000), point(35.0, 180_000), point(35.0, 240_000))

    assertEquals(2, defaultDepartureIndex(points, 0))
  }
}
