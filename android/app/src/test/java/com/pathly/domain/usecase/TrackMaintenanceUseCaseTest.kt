package com.pathly.domain.usecase

import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.policy.SmoothedPointsProjection
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.recording.FakeRecordedPoints
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.T0
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.ZoneOffset
import java.util.Date
import kotlin.uuid.Uuid

/**
 * [TrackMaintenanceUseCase]: 起動時の、総移動距離の埋め戻しと、欠落をまたいだ補正の点の作り直し（→ adr/0022）。
 * 記録中の補正の点の確定は記録中の集約（`RecordingTest`・`RecordingUseCaseTest`）。
 */
class TrackMaintenanceUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val points = FakeRecordedPoints()
  private val trackQueries = mockk<TrackQueries>(relaxed = true)
  private val useCase = TrackMaintenanceUseCase(testUnitOfWork(SmoothedPointsProjection(points)), tracks, trackQueries, points)

  // まっすぐ北へ等速で進む点の列（ジャンプの除外に引っかからない）。時刻は [times]（ミリ秒）。
  private fun straight(trackId: Uuid, times: List<Long>) = times.mapIndexed { i, t ->
    GpsPoint(
      id = (i + 1).toLong(),
      trackId = trackId,
      latitude = 35.0 + i * 0.0001,
      longitude = 139.0,
      altitude = null,
      accuracy = 5f,
      speed = null,
      bearing = null,
      timestamp = Date(t),
      createdAt = Date(t),
    )
  }

  private fun every10s(count: Int) = (0 until count).map { it * 10_000L }

  @Test
  fun backfill_usesStoredSmoothedPoints_withoutResmoothing() = runTest {
    // v11 以前の経路。保存済みの補正の点があるので、生の点は読まずにそれで距離を出す。
    tracks.put(testTrack(id = uuid(42)))
    points.smoothedPoints[TrackId(uuid(42))] = straight(uuid(42), every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns listOf(uuid(42))

    useCase.backfillMissingDistances()

    assertEquals(55.6, tracks[uuid(42)]!!.totalDistanceMeters!!, 1.0)
  }

  @Test
  fun backfill_withoutStoredSmoothedPoints_smoothsRawPoints() = runTest {
    tracks.put(testTrack(id = uuid(42)))
    points.rawPoints[TrackId(uuid(42))] = straight(uuid(42), every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns listOf(uuid(42))

    useCase.backfillMissingDistances()

    assertTrue(tracks[uuid(42)]!!.totalDistanceMeters!! > 0.0)
  }

  @Test
  fun backfill_andRename_atTheSameTime_keepBothValues() = runTest {
    // 総移動距離の埋め戻しと経路の名前の変更が重なっても、どちらも経路の集約を丸ごと読み書きするので、
    // Unit of Work のロックで順に行われ、どちらの値も残る（列ごとの書き込みが丸ごとの保存で消えない）。
    val unitOfWork = testUnitOfWork(SmoothedPointsProjection(points))
    val maintenance = TrackMaintenanceUseCase(unitOfWork, tracks, trackQueries, points)
    val clock = Clock.fixed(T0, ZoneOffset.UTC)
    val places = FakePlaceRepository()
    val trackEdit = TrackEditUseCase(unitOfWork, tracks, places, testPlaceAllocation(places, clock), TrackBackedPlaceStopsQueries(tracks), clock, testFacilityResolver(places), FakePhotoStore())
    tracks.put(testTrack(id = uuid(1)))
    points.smoothedPoints[TrackId(uuid(1))] = straight(uuid(1), every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns listOf(uuid(1))

    listOf(
      async { maintenance.backfillMissingDistances() },
      async { trackEdit.rename(uuid(1), "鎌倉") },
    ).awaitAll()

    val track = tracks[uuid(1)]!!
    assertEquals(55.6, track.totalDistanceMeters!!, 1.0)
    assertEquals("鎌倉", track.name)
  }

  @Test
  fun backfill_whenNothingMissing_doesNothing() = runTest {
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns emptyList()

    useCase.backfillMissingDistances()

    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun resmooth_whenStoredPointsHaveGap_rebuildsThemAndBakesDistance_inOneUnitOfWork() = runTest {
    // 保存済みの補正の点に 10 分の空白がある＝欠落をまたいで平均した頃のデータ（→ adr/0022）。
    tracks.put(testTrack(id = uuid(1)))
    points.smoothedPoints[TrackId(uuid(1))] = straight(uuid(1), listOf(0L, 10000L, 610000L)).toMutableList()
    points.rawPoints[TrackId(uuid(1))] = straight(uuid(1), every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIds() } returns listOf(uuid(1))
    coEvery { trackQueries.hasActiveTrack() } returns false

    assertTrue("やり切ったので二度目は要らない", useCase.resmoothGappedTracks())

    // 生の点から末尾まで作り直し（丸ごと差し替え）、距離もその点の列で焼き直す。
    assertEquals(6, points.smoothedPoints[TrackId(uuid(1))]!!.size)
    assertEquals(55.6, tracks[uuid(1)]!!.totalDistanceMeters!!, 1.0)
  }

  @Test
  fun resmooth_whenNoGap_leavesStoredPointsAlone() = runTest {
    tracks.put(testTrack(id = uuid(1)))
    val stored = straight(uuid(1), listOf(0L, 10000L, 20000L))
    points.smoothedPoints[TrackId(uuid(1))] = stored.toMutableList()
    coEvery { trackQueries.loadFinishedTrackIds() } returns listOf(uuid(1))

    assertTrue(useCase.resmoothGappedTracks())

    assertEquals(stored, points.smoothedPoints[TrackId(uuid(1))])
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun resmooth_whenRawPointsAreMissing_leavesStoredPointsAlone() = runTest {
    // 保存済みと生の点が食い違う壊れた状態。消して 0 行にする方が悪いので触らない。
    tracks.put(testTrack(id = uuid(1)))
    val stored = straight(uuid(1), listOf(0L, 610000L))
    points.smoothedPoints[TrackId(uuid(1))] = stored.toMutableList()
    coEvery { trackQueries.loadFinishedTrackIds() } returns listOf(uuid(1))

    assertTrue(useCase.resmoothGappedTracks())

    assertEquals(stored, points.smoothedPoints[TrackId(uuid(1))])
    assertNull(tracks[uuid(1)]!!.totalDistanceMeters)
  }

  @Test
  fun resmooth_whileRecording_isNotDoneYet() = runTest {
    // 記録中の経路には触らないので、やり切ったとは言えない（次の起動でやり直す）。
    coEvery { trackQueries.loadFinishedTrackIds() } returns emptyList()
    coEvery { trackQueries.hasActiveTrack() } returns true

    assertFalse(useCase.resmoothGappedTracks())
  }
}
