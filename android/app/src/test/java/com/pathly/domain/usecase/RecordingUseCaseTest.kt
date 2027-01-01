package com.pathly.domain.usecase

import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.policy.AddRecordedStopPolicy
import com.pathly.domain.policy.AllocateStayPlacePolicy
import com.pathly.domain.policy.CloseFinishedTrackPolicy
import com.pathly.domain.policy.RequestPlaceNamePolicy
import com.pathly.domain.policy.RequestPlaceRegionPolicy
import com.pathly.domain.policy.SmoothedPointsProjection
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.recording.FakeRecordedPoints
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.TrackSmoother
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.T0
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

/**
 * 記録を始める・点を受ける・終える（[RecordingUseCase]）。集約の Repository と点の列はメモリの偽物で、記録のポリシーは本番と同じものをつなぐ。
 * 立ち寄り中・手で始めた立ち寄りの判断そのものは `RecordingTest` で確かめる。
 */
class RecordingUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val recordings = FakeRecordingRepository()
  private val points = FakeRecordedPoints()
  private val clock: Clock = Clock.fixed(Instant.parse("2026-05-01T12:00:00Z"), ZoneOffset.UTC)

  /** 検出で作る場所には 100 から id を振る。 */
  private val places = FakePlaceRepository()
  private val allocation = testPlaceAllocation(places, clock)
  private val outbox = FakeOutbox()
  private val planLinks = mockk<PlanLinkQueries>().also { coEvery { it.loadPlanOfTrack(any()) } returns null }
  private val completion = mockk<PlanCompletionUseCase>()

  private val unitOfWork = testUnitOfWork(
    SmoothedPointsProjection(points),
    AllocateStayPlacePolicy(recordings, allocation),
    AddRecordedStopPolicy(tracks, allocation, clock),
    CloseFinishedTrackPolicy(tracks, clock),
    RequestPlaceNamePolicy(places, TrackBackedPlaceStopsQueries(tracks)),
    RequestPlaceRegionPolicy(),
    outbox = outbox,
  )
  private val useCase = RecordingUseCase(unitOfWork, tracks, recordings, points, planLinks, completion, clock)

  private fun point(lat: Double, lon: Double, timeSec: Long) = GpsPoint(
    id = 0L,
    trackId = uuid(1),
    latitude = lat,
    longitude = lon,
    altitude = null,
    accuracy = 5f,
    speed = null,
    bearing = null,
    timestamp = Date(T0.toEpochMilli() + timeSec * 1000L),
    createdAt = Date(0L),
  )

  // まっすぐ北へ等速で進む点列（ジャンプ除外に引っかからない）。
  private fun straight(count: Int, fromSec: Long = 0) = (0 until count).map { i -> point(35.0 + i * 0.0001, 139.0, fromSec + i * 10L) }

  // 50m 圏内に 4 分滞在して、遠くへ離れる。
  private fun visitThenLeave() = (0..8).map { i -> point(35.0 + (i % 2) * 0.0001, 139.0, i * 30L) } +
    (1..6).map { i -> point(35.0 + i * 0.0005, 139.0, 240 + i * 20L) }

  private val id = TrackId(uuid(1))

  @Test
  fun start_createsTrackAndRecordingTogether() = runTest {
    val trackId = useCase.start()

    assertEquals(true, tracks[trackId.value]?.recording)
    assertNotNull(recordings[trackId.value])
  }

  @Test
  fun record_confirmsSmoothedPrefixOnly_andAppendsDelta() = runTest {
    val trackId = useCase.start()

    useCase.record(trackId, straight(6))
    // window=5 → half=2。6 点なら確定は 4 点。
    assertEquals(4, points.smoothedCount(trackId))

    useCase.record(trackId, straight(2, fromSec = 60))
    assertEquals(6, points.smoothedCount(trackId))
    assertEquals("前の続きから書き足す", listOf(0, 4), points.appendedFrom)
  }

  @Test
  fun record_detectsFinishedVisit_andAddsStopToTrack() = runTest {
    val trackId = useCase.start()

    useCase.record(trackId, visitThenLeave())

    val stop = tracks.loadStopsOf(trackId.value).single()
    assertEquals(PlaceId(places.created()), stop.placeId)
    // 名前・地域は通信しないで、アウトボックスに積む（→ adr/0074）。
    assertEquals(setOf(ResolvePlaceRegion(PlaceId(places.created())), ResolvePlaceName(PlaceId(places.created()))), outbox.pending)
  }

  @Test
  fun record_whileDwelling_allocatesPlaceOnceForTheStay() = runTest {
    val trackId = useCase.start()
    val dwell = (0..12).map { i -> point(35.0 + (i % 2) * 0.0001, 139.0, i * 30L) }

    useCase.record(trackId, dwell.take(10))
    useCase.record(trackId, dwell.drop(10))

    assertTrue("滞在中は立ち寄りを保存しない", tracks.loadStopsOf(trackId.value).isEmpty())
    assertEquals(PlaceId(places.created()), recordings[trackId.value]?.currentStay?.placeId)
    assertEquals("1 つの滞在に 1 回だけ確保する", listOf(PlaceId(places.created())), places.all.map { it.id })
    assertTrue("立ち寄り中の場所の名前も、確保したときに積む", ResolvePlaceName(PlaceId(places.created())) in outbox.pending)
  }

  @Test
  fun finish_endsTrailingStay_bakesDistance_closesTrack_andDiscardsRecording() = runTest {
    val trackId = useCase.start()
    useCase.record(trackId, (0..12).map { i -> point(35.0 + (i % 2) * 0.0001, 139.0, i * 30L) })

    val finished = useCase.finish(trackId, T0.plusSeconds(600))

    assertEquals(trackId, finished?.trackId)
    assertNull(finished?.planCompletePrompt)
    val track = checkNotNull(tracks[trackId.value])
    assertEquals(false, track.recording)
    assertEquals(T0.plusSeconds(600), track.endTime)
    assertNotNull("総移動距離を焼き込む", track.totalDistanceMeters)
    assertEquals("末尾の滞在も確定する", 1, track.stops.size)
    assertNull("記録を終えたら記録中の集約は消す", recordings[trackId.value])
    assertEquals(13, points.smoothedCount(trackId))
    // 書き足した点は、経路全体を補正し直したものに差し替わる（→ adr/0096）。
    assertEquals(TrackSmoother.smooth(points.raw(trackId)), points.smoothedAfter(trackId, after = null))
  }

  @Test
  fun finish_withTooFewPoints_bakesZeroDistance() = runTest {
    val trackId = useCase.start()
    useCase.record(trackId, straight(1))

    useCase.finish(trackId, T0.plusSeconds(60))

    assertEquals(0.0, tracks[trackId.value]?.totalDistanceMeters)
  }

  @Test
  fun finish_whenLinkedPlanAsks_returnsPrompt() = runTest {
    val trackId = useCase.start()
    val prompt = mockk<PlanCompletePrompt>()
    coEvery { planLinks.loadPlanOfTrack(trackId) } returns PlanId(uuid(7))
    coEvery { completion.checkOnStop(uuid(7), any()) } returns prompt

    val finished = useCase.finish(trackId, T0.plusSeconds(60))

    assertSame(prompt, finished?.planCompletePrompt)
  }

  @Test
  fun finish_whenNotRecording_returnsNull_andWritesNothing() = runTest {
    tracks.put(testTrack(id = uuid(1), recording = false))

    assertNull(useCase.finish(id, T0.plusSeconds(60)))
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun recordingTrackWithoutAggregate_startsDetectionAfterLastStop() = runTest {
    // 記録の集約ができる前から記録中だった経路: 到達点は確定した立ち寄りの最後の出発。
    tracks.put(testTrack(id = uuid(1), recording = true, stops = listOf(testStop(id = uuid(1), placeId = uuid(5), arrivalMin = 0, departureMin = 10))))

    useCase.resume(id)

    assertEquals(T0.plusSeconds(600), recordings[uuid(1)]?.detectionBoundary)
  }
}
