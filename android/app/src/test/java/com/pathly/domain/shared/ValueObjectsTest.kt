package com.pathly.domain.shared

import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Date

/**
 * 値オブジェクトの決まり（→ docs/designs/domain-model.md の「値オブジェクト」）。作れた時点で正しく、だめなら作れない。
 */
class ValueObjectsTest {

  @Test
  fun placeName_trimsSurroundingSpaces_includingFullWidth() {
    assertEquals("東京タワー", PlaceName.of("  東京タワー\n")?.value)
    assertEquals("東京タワー", PlaceName.of("　東京タワー　")?.value)
    assertEquals("東京 タワー", PlaceName.of(" 東京 タワー ")?.value)
  }

  @Test
  fun placeName_blankMeansNoName() {
    assertNull(PlaceName.of(null))
    assertNull(PlaceName.of(""))
    assertNull(PlaceName.of(" 　\n"))
  }

  @Test
  fun placeName_equalAfterTrimming() {
    assertEquals(PlaceName.of("公園"), PlaceName.of(" 公園 "))
  }

  @Test
  fun note_trimsSurroundingSpaces_keepsInnerLines() {
    assertEquals("1 行目\n2 行目", Note.of("\n1 行目\n2 行目  ")?.value)
  }

  @Test
  fun note_blankMeansNoNote() {
    assertNull(Note.of(null))
    assertNull(Note.of("   "))
  }

  @Test
  fun stayPeriod_arrivalMustNotBeAfterDeparture() {
    val arrival = Instant.parse("2026-12-10T10:00:00Z")
    assertThrows(IllegalArgumentException::class.java) { StayPeriod(arrival, arrival.minusSeconds(1)) }
  }

  @Test
  fun stayPeriod_arrivalEqualToDepartureIsAllowed() {
    // 押してすぐ離れた「今ここを立ち寄り」。
    val at = Instant.parse("2026-12-10T10:00:00Z")
    assertEquals(Duration.ZERO, StayPeriod(at, at).duration)
  }

  @Test
  fun stayPeriod_convertsFromAndToDates() {
    val arrival = Date(1_000_000L)
    val departure = Date(1_600_000L)
    val period = StayPeriod.of(arrival, departure)
    assertEquals(Duration.ofMinutes(10), period.duration)
    assertEquals(arrival, period.arrivalAsDate())
    assertEquals(departure, period.departureAsDate())
    assertThrows(IllegalArgumentException::class.java) { StayPeriod.of(departure, arrival) }
  }

  @Test
  fun visitDate_todayOrEarlierOnly() {
    val today = LocalDate.of(2026, 12, 10)
    assertEquals(today, VisitDate.of(today, today).value)
    assertEquals(LocalDate.of(2001, 1, 1), VisitDate.of(LocalDate.of(2001, 1, 1), today).value)
    assertThrows(IllegalArgumentException::class.java) { VisitDate.of(today.plusDays(1), today) }
  }

  @Test
  fun coordinate_rejectsOutOfRange() {
    assertThrows(IllegalArgumentException::class.java) { Coordinate(90.1, 0.0) }
    assertThrows(IllegalArgumentException::class.java) { Coordinate(-90.1, 0.0) }
    assertThrows(IllegalArgumentException::class.java) { Coordinate(0.0, 180.1) }
    assertThrows(IllegalArgumentException::class.java) { Coordinate(0.0, -180.1) }
    assertThrows(IllegalArgumentException::class.java) { Coordinate(Double.NaN, 0.0) }
    Coordinate(90.0, -180.0)
  }

  @Test
  fun coordinate_distanceIsSymmetricAndZeroToItself() {
    val a = Coordinate(35.0, 135.0)
    val b = Coordinate(35.001, 135.0)
    assertEquals(0.0, a.distanceTo(a), 0.0)
    assertEquals(a.distanceTo(b), b.distanceTo(a), 1e-9)
    // 緯度 0.001 度 ≒ 111 m
    assertEquals(111.2, a.distanceTo(b), 0.5)
  }

  @Test
  fun idsOfDifferentKindsAreDifferentTypes() {
    // 同じ値でも別の型（取り違えはコンパイルで落ちる。ここでは等しさが値で決まることだけを見る）。
    assertEquals(PlaceId(uuid(1)), PlaceId(uuid(1)))
    assertEquals(uuid(1), StopId(uuid(1)).value)
  }
}
