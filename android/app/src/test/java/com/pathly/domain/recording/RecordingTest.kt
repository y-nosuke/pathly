package com.pathly.domain.recording

import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

/** 記録中の集約（[Recording]）の判断: 点を受けて記録中の立ち寄りを決め、イベントを出す（→ docs/specs/recording.md・docs/specs/stops.md）。 */
class RecordingTest {

  private val trackId = TrackId(uuid(1))

  private fun sec(s: Long): Instant = Instant.ofEpochSecond(s)

  private fun point(lat: Double, lon: Double, timeSec: Long) = GpsPoint(
    id = 0L,
    trackId = uuid(1),
    latitude = lat,
    longitude = lon,
    altitude = null,
    accuracy = 5f,
    speed = null,
    bearing = null,
    timestamp = Date(timeSec * 1000L),
    createdAt = Date(0L),
  )

  // 50m 圏内に 4 分滞在 → 遠くへ移動（離脱）。確定した立ち寄り 1 件。
  private fun finishedVisit() = listOf(
    point(35.0000, 139.0000, 0),
    point(35.0001, 139.0000, 60),
    point(35.0000, 139.0001, 120),
    point(35.0001, 139.0001, 180),
    point(35.0000, 139.0000, 240),
    point(35.0100, 139.0100, 300), // 約 1.4km 離れる＝離脱
  )

  // 50m 圏内に 4 分滞在したまま（末尾まで滞在中）。
  private fun dwelling() = finishedVisit().dropLast(1)

  private val inside = point(35.0, 139.0, 240)
  private val outside = point(35.01, 139.01, 300)

  /** 補正の点が全部保存済みとして渡す（検出だけを見る）。[stored] は到達点より後の保存済みの点。 */
  private fun Recording.feed(stored: List<GpsPoint>, latest: GpsPoint?, isFinal: Boolean = false): List<DomainEvent> {
    val tail = stored.filter { p -> detectionBoundary.let { it == null || p.timestamp.toInstant().isAfter(it) } }
    recordPoints(smoothed = stored, persistedSmoothedCount = stored.size, storedTail = tail, latest = latest, isFinal = isFinal)
    return pullEvents()
  }

  private fun Recording.startHere(placeId: Uuid, pressedSec: Long, created: Boolean = false) {
    startStay(PlaceId(placeId), created, Coordinate(35.0, 139.0), sec(pressedSec))
  }

  private fun List<DomainEvent>.stopsEnded() = filterIsInstance<StopEnded>()

  // ---- 補正の点 ----

  @Test
  fun recordPoints_whenNotFinal_confirmsPrefixExcludingTheLookahead() {
    // 先を 2 点見て決めるので、6 点なら確定は 4 点（seq 0..3）。
    val recording = Recording.start(trackId)
    val smoothed = finishedVisit()

    recording.recordPoints(smoothed, persistedSmoothedCount = 0, storedTail = emptyList(), latest = null, isFinal = false)

    val recorded = recording.pullEvents().filterIsInstance<PointsRecorded>().single()
    assertEquals(0, recorded.firstSeq)
    assertEquals(smoothed.take(4), recorded.points)
  }

  @Test
  fun recordPoints_whenFinal_replacesAllSmoothedPoints() {
    // 終えるときは全体を平滑化し直した点に丸ごと差し替える（書き足さない）。
    val recording = Recording.start(trackId)
    val smoothed = finishedVisit()

    recording.recordPoints(smoothed, persistedSmoothedCount = 4, storedTail = emptyList(), latest = null, isFinal = true)

    val events = recording.pullEvents()
    assertEquals(smoothed, events.filterIsInstance<PointsSmoothed>().single().points)
    assertTrue(events.filterIsInstance<PointsRecorded>().isEmpty())
  }

  @Test
  fun recordPoints_whenNothingNewlyConfirmed_recordsNoPoints() {
    val recording = Recording.start(trackId)

    recording.recordPoints(finishedVisit(), persistedSmoothedCount = 4, storedTail = emptyList(), latest = null, isFinal = false)

    assertTrue(recording.pullEvents().filterIsInstance<PointsRecorded>().isEmpty())
  }

  // ---- 検出 ----

  @Test
  fun finishedVisit_endsStopWithoutPlace_andAdvancesBoundary() {
    val recording = Recording.start(trackId)

    val events = recording.feed(finishedVisit(), latest = outside)

    val ended = events.stopsEnded().single()
    assertNull("場所は追加のポリシーが確保する", ended.placeId)
    assertEquals(periodOfSeconds(0, 240), ended.period)
    assertEquals(sec(240), recording.detectionBoundary)
    assertNull(recording.currentStay)
  }

  @Test
  fun dwelling_startsStopOnce_andShowsItAfterPlaceIsAssigned() {
    val recording = Recording.start(trackId)

    val first = recording.feed(dwelling(), latest = inside)

    val started = first.filterIsInstance<StopStarted>().single()
    assertEquals(sec(0), started.arrival)
    assertTrue("滞在中は保存しない", first.stopsEnded().isEmpty())
    assertNull("場所がまだ無いので見せない", recording.currentStay)

    recording.assignStayPlace(started.arrival, PlaceId(uuid(20)))
    assertEquals(PlaceId(uuid(20)), recording.currentStay?.placeId)

    // 次の点でも同じ滞在なら、場所を確保し直さない（→ adr/0023。1 つの滞在に 1 回）。
    val second = recording.feed(dwelling(), latest = inside)
    assertTrue(second.filterIsInstance<StopStarted>().isEmpty())
    assertEquals(PlaceId(uuid(20)), recording.currentStay?.placeId)
  }

  @Test
  fun dwellThenFinalize_reusesPlaceAssignedForThatStay() {
    val recording = Recording.start(trackId)
    recording.feed(dwelling(), latest = inside)
    recording.assignStayPlace(sec(0), PlaceId(uuid(7)))

    val events = recording.feed(finishedVisit(), latest = outside)

    assertEquals("確定した立ち寄りは滞在中に確保した場所を使う", PlaceId(uuid(7)), events.stopsEnded().single().placeId)
    assertNull(recording.detectedStay)
  }

  @Test
  fun dwelling_whenLatestLeftRadius_hidesStayDespiteLaggingSmoothed() {
    // 補正の末尾はまだ滞在中でも、生の現在地が半径の外なら見せない（場所も確保しない）。保存には効かない。
    val recording = Recording.start(trackId)

    val events = recording.feed(dwelling(), latest = outside)

    assertTrue(events.filterIsInstance<StopStarted>().isEmpty())
    assertTrue(events.stopsEnded().isEmpty())
    assertNull(recording.currentStay)
  }

  @Test
  fun dwelling_whenFinal_endsTheTrailingStay() {
    val recording = Recording.start(trackId)

    val events = recording.feed(dwelling(), latest = inside, isFinal = true)

    assertEquals(periodOfSeconds(0, 240), events.stopsEnded().single().period)
    assertNull(recording.detectedStay)
  }

  @Test
  fun afterUserDeletesStopMidRecording_doesNotDetectItAgain() {
    // 到達点は削除で下げないので、消した立ち寄りの区間は検出に入らない（退行防止）。
    val recording = Recording.start(trackId)
    recording.feed(finishedVisit(), latest = outside)

    val again = recording.feed(finishedVisit(), latest = outside)

    assertTrue(again.stopsEnded().isEmpty())
  }

  // ---- 今ここを立ち寄り ----

  @Test
  fun startStay_showsAtOnce_withoutEndingAStop() {
    val recording = Recording.start(trackId)

    recording.startHere(placeId = uuid(1), pressedSec = 30)

    val current = checkNotNull(recording.currentStay)
    assertEquals(PlaceId(uuid(1)), current.placeId)
    assertEquals(sec(30), current.period.arrival)
    // 場所が決まったことだけを出す（名前を後で引くため → adr/0074）。立ち寄りはまだ確定しない。
    assertEquals(listOf(StayPlaceAssigned(trackId, PlaceId(uuid(1)))), recording.pullEvents())
  }

  @Test
  fun startStay_thenLeave_endsOnceFromPressTime_andSkipsDetectedDuplicate() {
    val recording = Recording.start(trackId)
    recording.startHere(placeId = uuid(1), pressedSec = 30)

    val stillInside = recording.feed(dwelling(), latest = inside)
    assertTrue("手で始めたあいだは検出の場所を確保しない", stillInside.filterIsInstance<StopStarted>().isEmpty())
    assertEquals(PlaceId(uuid(1)), recording.currentStay?.placeId)

    val leftJustNow = recording.feed(finishedVisit(), latest = outside)
    assertTrue("外に出ただけでは確定しない", leftJustNow.stopsEnded().isEmpty())

    val leftAMinute = recording.feed(finishedVisit(), latest = point(35.01, 139.01, 360))
    val ended = leftAMinute.stopsEnded().single()
    assertEquals(PlaceId(uuid(1)), ended.placeId)
    assertEquals("押した時刻〜最後に中にいた時刻", periodOfSeconds(30, 240), ended.period)
    assertNull(recording.currentStay)
  }

  @Test
  fun startStay_leftWithinMinutes_isStillKept() {
    // 押してすぐ（3 分未満）離れても、自分で押したので立ち寄りとして残す。
    val recording = Recording.start(trackId)
    recording.startHere(placeId = uuid(1), pressedSec = 30)

    recording.feed(emptyList(), latest = point(35.01, 139.01, 60))
    val events = recording.feed(emptyList(), latest = point(35.01, 139.01, 120))

    assertEquals(periodOfSeconds(30, 30), events.stopsEnded().single().period)
  }

  @Test
  fun startStay_singleJumpOutside_doesNotEnd() {
    // 屋内の GPS の飛びで 1 点だけ外に出ても、すぐ中に戻れば確定しない。
    val recording = Recording.start(trackId)
    recording.startHere(placeId = uuid(1), pressedSec = 30)

    val events = listOf(point(35.01, 139.01, 60), point(35.0, 139.0, 90), point(35.01, 139.01, 130))
      .flatMap { recording.feed(emptyList(), latest = it) }

    assertTrue(events.stopsEnded().isEmpty())
    assertEquals(sec(90), recording.currentStay?.period?.departure)
  }

  @Test
  fun startStay_repick_releasesPlaceMadeForIt_andKeepsArrival() {
    val recording = Recording.start(trackId)
    recording.startHere(placeId = uuid(1), pressedSec = 30, created = true)

    recording.startHere(placeId = uuid(2), pressedSec = 200, created = true)

    assertEquals(
      listOf(StayPlaceAssigned(trackId, PlaceId(uuid(1))), StayPlaceReleased(trackId, PlaceId(uuid(1)), createdForStay = true), StayPlaceAssigned(trackId, PlaceId(uuid(2)))),
      recording.pullEvents(),
    )
    assertEquals(PlaceId(uuid(2)), recording.currentStay?.placeId)
    assertEquals(sec(30), recording.currentStay?.period?.arrival)
  }

  @Test
  fun startStay_whileDetectedStayShown_keepsArrival_andReleasesDetectedPlace() {
    val recording = Recording.start(trackId)
    recording.feed(dwelling(), latest = inside)
    recording.assignStayPlace(sec(0), PlaceId(uuid(5)))

    recording.startHere(placeId = uuid(6), pressedSec = 200)

    assertEquals(
      listOf(StayPlaceAssigned(trackId, PlaceId(uuid(5))), StayPlaceReleased(trackId, PlaceId(uuid(5)), createdForStay = false), StayPlaceAssigned(trackId, PlaceId(uuid(6)))),
      recording.pullEvents(),
    )
    assertEquals(sec(0), recording.currentStay?.period?.arrival)
    assertNull(recording.detectedStay)
  }

  @Test
  fun noteAndArrival_goIntoEndedStop() {
    val recording = Recording.start(trackId)
    recording.startHere(placeId = uuid(1), pressedSec = 30)

    recording.editStayNote(Note.of("ケーキがおいしい"))
    recording.editStayArrival(sec(10))
    assertEquals("ケーキがおいしい", recording.currentStay?.note?.value)
    // 記録を止めたときに立ち寄り中なら、最後の点の時刻で確定する。
    val events = recording.feed(emptyList(), latest = point(35.0, 139.0, 500), isFinal = true)

    val ended = events.stopsEnded().single()
    assertEquals("ケーキがおいしい", ended.note?.value)
    assertEquals(periodOfSeconds(10, 500), ended.period)
  }

  @Test
  fun editingDetectedStay_takesItOverAsManual_anchoredAtStayCenter() {
    val recording = Recording.start(trackId)
    recording.feed(dwelling(), latest = inside)
    recording.assignStayPlace(sec(0), PlaceId(uuid(5)))

    recording.editStayNote(Note.of("メモ"))

    val manual = checkNotNull(recording.manualStay)
    assertEquals(PlaceId(uuid(5)), manual.placeId)
    assertEquals(sec(0), manual.arrival)
    assertEquals(35.00004, manual.anchor.latitude, 1e-5)
    assertNull(recording.detectedStay)
  }

  @Test
  fun dismissDetectedStay_hides_andNeverEndsIt() {
    val recording = Recording.start(trackId)
    recording.feed(dwelling(), latest = inside)
    recording.assignStayPlace(sec(0), PlaceId(uuid(5)))

    recording.dismissStay()

    assertEquals(listOf(StayPlaceAssigned(trackId, PlaceId(uuid(5))), StayPlaceReleased(trackId, PlaceId(uuid(5)), createdForStay = false)), recording.pullEvents())
    assertNull(recording.currentStay)
    val again = recording.feed(dwelling(), latest = inside)
    assertTrue("やめたあとは出し直さない", again.filterIsInstance<StopStarted>().isEmpty())
    assertNull(recording.currentStay)
    val finished = recording.feed(dwelling(), latest = inside, isFinal = true)
    assertTrue(finished.stopsEnded().isEmpty())
  }

  // ---- 場所をまとめた・終える ----

  @Test
  fun repointPlace_replacesHeldPlace() {
    val recording = Recording.start(trackId)
    recording.startHere(placeId = uuid(2), pressedSec = 30)

    assertTrue(recording.repointPlace(PlaceId(uuid(2)), PlaceId(uuid(1))))
    assertEquals(setOf(PlaceId(uuid(1))), recording.heldPlaces)
    assertEquals(false, recording.repointPlace(PlaceId(uuid(9)), PlaceId(uuid(1))))
  }

  @Test
  fun finish_recordsFinishedAfterTheEndedStops() {
    val recording = Recording.start(trackId)

    recording.recordPoints(dwelling(), dwelling().size, dwelling(), inside, isFinal = true)
    recording.finish(sec(600), totalDistanceMeters = 12.5)

    val events = recording.pullEvents()
    assertTrue("立ち寄りを足してから閉じる（→ adr/0021）", events.indexOfFirst { it is StopEnded } < events.indexOfFirst { it is RecordingFinished })
    assertEquals(RecordingFinished(trackId, sec(600), 12.5), events.last())
  }
}
