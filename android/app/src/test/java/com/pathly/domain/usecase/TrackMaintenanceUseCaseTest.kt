package com.pathly.domain.usecase

import com.pathly.domain.policy.SmoothedPointsProjection
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.recording.FakeRecordedPoints
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.T0
import com.pathly.domain.track.testTrack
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
  private fun straight(trackId: Long, times: List<Long>) = times.mapIndexed { i, t ->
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
    tracks.put(testTrack(id = 42L))
    points.smoothedPoints[TrackId(42L)] = straight(42L, every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns listOf(42L)

    useCase.backfillMissingDistances()

    assertEquals(55.6, tracks[42]!!.totalDistanceMeters!!, 1.0)
  }

  @Test
  fun backfill_withoutStoredSmoothedPoints_smoothsRawPoints() = runTest {
    tracks.put(testTrack(id = 42L))
    points.rawPoints[TrackId(42L)] = straight(42L, every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns listOf(42L)

    useCase.backfillMissingDistances()

    assertTrue(tracks[42]!!.totalDistanceMeters!! > 0.0)
  }

  @Test
  fun backfill_andRename_atTheSameTime_keepBothValues() = runTest {
    // 総移動距離の埋め戻しと経路の名前の変更が重なっても、どちらも経路の集約を丸ごと読み書きするので、
    // Unit of Work のロックで順に行われ、どちらの値も残る（列ごとの書き込みが丸ごとの保存で消えない）。
    val unitOfWork = testUnitOfWork(SmoothedPointsProjection(points))
    val maintenance = TrackMaintenanceUseCase(unitOfWork, tracks, trackQueries, points)
    val trackEdit = TrackEditUseCase(unitOfWork, tracks, Clock.fixed(T0, ZoneOffset.UTC))
    tracks.put(testTrack(id = 1L))
    points.smoothedPoints[TrackId(1L)] = straight(1L, every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIdsWithoutDistance() } returns listOf(1L)

    listOf(
      async { maintenance.backfillMissingDistances() },
      async { trackEdit.rename(1L, "鎌倉") },
    ).awaitAll()

    val track = tracks[1]!!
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
    tracks.put(testTrack(id = 1L))
    points.smoothedPoints[TrackId(1L)] = straight(1L, listOf(0L, 10_000L, 610_000L)).toMutableList()
    points.rawPoints[TrackId(1L)] = straight(1L, every10s(6)).toMutableList()
    coEvery { trackQueries.loadFinishedTrackIds() } returns listOf(1L)
    coEvery { trackQueries.hasActiveTrack() } returns false

    assertTrue("やり切ったので二度目は要らない", useCase.resmoothGappedTracks())

    // 生の点から末尾まで作り直し（丸ごと差し替え）、距離もその点の列で焼き直す。
    assertEquals(6, points.smoothedPoints[TrackId(1L)]!!.size)
    assertEquals(55.6, tracks[1]!!.totalDistanceMeters!!, 1.0)
  }

  @Test
  fun resmooth_whenNoGap_leavesStoredPointsAlone() = runTest {
    tracks.put(testTrack(id = 1L))
    val stored = straight(1L, listOf(0L, 10_000L, 20_000L))
    points.smoothedPoints[TrackId(1L)] = stored.toMutableList()
    coEvery { trackQueries.loadFinishedTrackIds() } returns listOf(1L)

    assertTrue(useCase.resmoothGappedTracks())

    assertEquals(stored, points.smoothedPoints[TrackId(1L)])
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun resmooth_whenRawPointsAreMissing_leavesStoredPointsAlone() = runTest {
    // 保存済みと生の点が食い違う壊れた状態。消して 0 行にする方が悪いので触らない。
    tracks.put(testTrack(id = 1L))
    val stored = straight(1L, listOf(0L, 610_000L))
    points.smoothedPoints[TrackId(1L)] = stored.toMutableList()
    coEvery { trackQueries.loadFinishedTrackIds() } returns listOf(1L)

    assertTrue(useCase.resmoothGappedTracks())

    assertEquals(stored, points.smoothedPoints[TrackId(1L)])
    assertNull(tracks[1]!!.totalDistanceMeters)
  }

  @Test
  fun resmooth_whileRecording_isNotDoneYet() = runTest {
    // 記録中の経路には触らないので、やり切ったとは言えない（次の起動でやり直す）。
    coEvery { trackQueries.loadFinishedTrackIds() } returns emptyList()
    coEvery { trackQueries.hasActiveTrack() } returns true

    assertFalse(useCase.resmoothGappedTracks())
  }
}
