package com.pathly.domain.usecase

import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.RecordingPolicy
import com.pathly.domain.track.TrackFinalized
import com.pathly.domain.track.at
import com.pathly.domain.track.testTrack
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.ZoneOffset
import java.util.Date

/** 記録の経路を始める・終える・総移動距離を焼き込む手順。 */
class TrackRecordingUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val clock = Clock.fixed(at(1000), ZoneOffset.UTC)
  private val recorded = RecordingPolicy()
  private val unitOfWork = testUnitOfWork(recorded)
  private val useCase = TrackRecordingUseCase(unitOfWork, tracks, clock)
  private val editUseCase = TrackEditUseCase(unitOfWork, tracks, io.mockk.mockk(relaxed = true), clock)

  @Test
  fun start_createsRecordingTrack_thenFinishClosesIt() = runTest {
    val id = useCase.start()

    assertTrue(tracks[id]!!.recording)
    assertEquals(at(1000), tracks[id]?.startTime)

    useCase.finish(id, Date.from(at(1100)))

    assertFalse(tracks[id]!!.recording)
    assertEquals(at(1100), tracks[id]?.endTime)
    assertEquals(listOf(TrackFinalized(TrackId(id))), recorded.events)
  }

  @Test
  fun bakeDistance_andRename_atTheSameTime_keepBothValues() = runTest {
    // 記録を止めた補正が総移動距離を書くのと、経路の名前を変えるのが重なっても、どちらも経路の集約を丸ごと読み書きするので、
    // Unit of Work のロックで順に行われ、どちらの値も残る（列ごとの書き込みが丸ごとの保存で消えない）。
    tracks.put(testTrack(recording = true))

    listOf(
      async { useCase.bakeDistance(1L, 1234.5) },
      async { editUseCase.rename(1L, "鎌倉") },
      async { useCase.finish(1L, Date.from(at(900))) },
    ).awaitAll()

    val track = tracks[1]!!
    assertEquals(1234.5, track.totalDistanceMeters!!, 0.0)
    assertEquals("鎌倉", track.name)
    assertFalse(track.recording)
  }
}
