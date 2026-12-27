package com.pathly.domain.query

import com.pathly.domain.weather.WeatherSpot
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/** 天気を添える立ち寄りの選び方。→ docs/specs/tracks.md の「立ち寄りの天気」 */
class StopWeatherTargetTest {

  private val zone = ZoneId.of("Asia/Tokyo")
  private val later = Instant.parse("2026-12-31T00:00:00Z")

  private fun stop(id: Int, arrival: String, latitude: Double = 35.0, longitude: Double = 139.0) = StopView(
    id = uuid(id),
    place = PlaceView(
      id = uuid(100 + id),
      name = null,
      latitude = latitude,
      longitude = longitude,
      note = null,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    trackId = uuid(1),
    arrivalTime = Date.from(Instant.parse(arrival)),
    departureTime = Date.from(Instant.parse(arrival).plusSeconds(600)),
  )

  private fun ids(vararg stops: StopView, now: Instant = later): List<Uuid> = stopWeatherTargets(stops.toList(), now, zone).map { it.stopId }

  @Test
  fun firstStopOfDay_andStopsFarFromLastShown() {
    val first = stop(1, "2026-12-20T01:00:00Z")
    val near = stop(2, "2026-12-20T02:00:00Z", latitude = 35.3)
    val far = stop(3, "2026-12-20T03:00:00Z", latitude = 35.6)
    val nearFar = stop(4, "2026-12-20T04:00:00Z", latitude = 35.5)

    assertEquals(listOf(uuid(1), uuid(3)), ids(nearFar, far, near, first))
  }

  @Test
  fun eachDayInDeviceZone_startsOver() {
    // 15:30 UTC は日本では翌日の 0:30。
    val evening = stop(1, "2026-12-20T14:30:00Z")
    val afterMidnight = stop(2, "2026-12-20T15:30:00Z")

    assertEquals(listOf(uuid(1), uuid(2)), ids(evening, afterMidnight))
  }

  @Test
  fun notShown_untilTheArrivalHourEnds() {
    val stop = stop(1, "2026-12-20T01:30:00Z")

    assertEquals(emptyList<Uuid>(), ids(stop, now = Instant.parse("2026-12-20T01:59:59Z")))
    assertEquals(listOf(uuid(1)), ids(stop, now = Instant.parse("2026-12-20T02:00:00Z")))
  }

  @Test
  fun spot_isArrivalHourAndRoundedCoordinates() {
    val target = stopWeatherTargets(listOf(stop(1, "2026-12-20T01:30:00Z", 35.325678, 139.556123)), later, zone).single()

    assertEquals(WeatherSpot(Instant.parse("2026-12-20T01:00:00Z"), 35.33, 139.56), target.spot)
  }
}
