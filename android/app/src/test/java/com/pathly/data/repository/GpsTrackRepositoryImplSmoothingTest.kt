package com.pathly.data.repository

import com.pathly.data.local.dao.GpsPointDao
import com.pathly.data.local.dao.GpsTrackDao
import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.entity.GpsPointEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.domain.usecase.TrackEditUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/**
 * [GpsTrackRepositoryImpl] の補正の点の後始末（総移動距離の埋め戻し・欠けた補正の点の作り直し）を検証する。
 * 記録中の補正の点の確定は記録中の集約（`RecordingTest`・`RecordingUseCaseTest`）。
 */
class GpsTrackRepositoryImplSmoothingTest {

  private val gpsTrackDao = mockk<GpsTrackDao>(relaxed = true)
  private val gpsPointDao = mockk<GpsPointDao>(relaxed = true)
  private val smoothedPointDao = mockk<SmoothedPointDao>(relaxed = true)
  private val stopDao = mockk<StopDao>(relaxed = true)

  /** 総移動距離の焼き込みは経路の集約を通す（ここでは渡した値だけを見る）。 */
  private val trackEdit = mockk<TrackEditUseCase>(relaxed = true)
  private val repository = GpsTrackRepositoryImpl(
    gpsTrackDao,
    gpsPointDao,
    smoothedPointDao,
    stopDao,
    trackEdit,
  )

  // まっすぐ北へ等速で進む点列（ジャンプ除外に引っかからない）。
  private fun straightPoints(count: Int) = (0 until count).map { i ->
    GpsPointEntity(
      id = (i + 1).toLong(),
      trackId = 1L,
      latitude = 35.0 + i * 0.0001,
      longitude = 139.0,
      accuracy = 5f,
      timestamp = Date(i * 10_000L),
    )
  }

  @Test
  fun backfill_usesPersistedSmoothedPoints_withoutResmoothing() = runTest {
    // v11 以前の経路。保存済みの補正後点列があるので、生点は読まずにそれで距離を出す。
    coEvery { gpsTrackDao.getFinishedTrackIdsWithoutDistance() } returns listOf(42L)
    coEvery { smoothedPointDao.getByTrack(42L) } returns (0 until 6).map { i ->
      SmoothedPointEntity(
        trackId = 42L,
        seq = i,
        latitude = 35.0 + i * 0.0001,
        longitude = 139.0,
        timestamp = Date(i * 10_000L),
      )
    }

    repository.backfillMissingDistances()

    val meters = slot<Double>()
    coVerify { trackEdit.bakeDistance(42L, capture(meters)) }
    assertEquals(55.6, meters.captured, 1.0)
    coVerify(exactly = 0) { gpsPointDao.getPointsByTrackIdSync(42L) }
  }

  @Test
  fun backfill_whenNothingMissing_doesNothing() = runTest {
    coEvery { gpsTrackDao.getFinishedTrackIdsWithoutDistance() } returns emptyList()

    repository.backfillMissingDistances()

    coVerify(exactly = 0) { trackEdit.bakeDistance(any(), any()) }
  }

  // 保存済みの補正点（作り直しの判定に使う。平滑化は時刻を動かさないので欠落はここでも見える）。
  private fun storedSmoothed(times: List<Long>) = times.mapIndexed { i, t ->
    SmoothedPointEntity(
      trackId = 1L,
      seq = i,
      latitude = 35.0 + i * 0.0001,
      longitude = 139.0,
      timestamp = Date(t),
    )
  }

  @Test
  fun resmooth_whenStoredPointsHaveGap_rebuildsThem() = runTest {
    // 保存済みの補正点に10分の空白がある＝欠落をまたいで平均した頃のデータ（→ adr/0022）。
    coEvery { gpsTrackDao.getFinishedTrackIds() } returns listOf(1L)
    coEvery { smoothedPointDao.getByTrack(1L) } returns storedSmoothed(listOf(0L, 10_000L, 610_000L))
    coEvery { gpsPointDao.getPointsByTrackIdSync(1L) } returns straightPoints(6)
    coEvery { smoothedPointDao.countByTrack(1L) } returns 0
    coEvery { gpsTrackDao.getActiveTrack() } returns null

    assertTrue("やり切ったので二度目は要らない", repository.resmoothGappedTracks())

    // 消してから入れ直すのではなく、原子的に差し替える（途中で死んでも0行で残らない）。
    val rows = slot<List<SmoothedPointEntity>>()
    coVerify { smoothedPointDao.replaceForTrack(1L, capture(rows)) }
    assertEquals("末尾まで作り直す", 6, rows.captured.size)
    assertEquals(listOf(0, 1, 2, 3, 4, 5), rows.captured.map { it.seq })
    coVerify(exactly = 0) { smoothedPointDao.deleteByTrack(any()) }
    // 距離も焼き直す（作り直した点列で測り直すため）。
    coVerify { trackEdit.bakeDistance(1L, any()) }
  }

  @Test
  fun resmooth_whenNoGap_leavesStoredPointsAlone() = runTest {
    coEvery { gpsTrackDao.getFinishedTrackIds() } returns listOf(1L)
    coEvery { smoothedPointDao.getByTrack(1L) } returns storedSmoothed(listOf(0L, 10_000L, 20_000L))
    coEvery { gpsTrackDao.getActiveTrack() } returns null

    assertTrue(repository.resmoothGappedTracks())

    coVerify(exactly = 0) { smoothedPointDao.replaceForTrack(any(), any()) }
    coVerify(exactly = 0) { trackEdit.bakeDistance(any(), any()) }
  }

  @Test
  fun resmooth_whenRawPointsAreMissing_leavesStoredPointsAlone() = runTest {
    // 保存済みと生点が食い違う壊れた状態。消して0行にする方が悪いので触らない。
    coEvery { gpsTrackDao.getFinishedTrackIds() } returns listOf(1L)
    coEvery { smoothedPointDao.getByTrack(1L) } returns storedSmoothed(listOf(0L, 610_000L))
    coEvery { gpsPointDao.getPointsByTrackIdSync(1L) } returns emptyList()
    coEvery { gpsTrackDao.getActiveTrack() } returns null

    assertTrue(repository.resmoothGappedTracks())

    coVerify(exactly = 0) { smoothedPointDao.replaceForTrack(any(), any()) }
  }

  @Test
  fun resmooth_whileRecording_isNotDoneYet() = runTest {
    // 記録中の経路には触らないので、やり切ったとは言えない（次の起動でやり直す）。
    coEvery { gpsTrackDao.getFinishedTrackIds() } returns emptyList()
    coEvery { gpsTrackDao.getActiveTrack() } returns GpsTrackEntity(id = 9L, startTime = Date(0L))

    assertFalse(repository.resmoothGappedTracks())
  }
}
