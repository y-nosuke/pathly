package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.track.Track
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.domain.usecase.TrackRecordingUseCase
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Date

/**
 * 経路の集約の Repository（[RoomTrackRepository]）を本物の Room と本物の Unit of Work で通す。
 * 保存は「読んだ姿との差分」だけを書くこと・取り消しで元の id のまま戻ること・列ごとの書き込みが丸ごとの保存で消えないことを見る。
 */
@RunWith(AndroidJUnit4::class)
class RoomTrackRepositoryTest {

  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit
  private var placeA = 0L
  private var placeB = 0L

  private val t0: Instant = Instant.parse("2026-05-01T00:00:00Z")
  private fun at(minutes: Long): Instant = t0.plusSeconds(minutes * 60)

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    kit = PlaceAggregateTestKit(database)
    placeA = database.placeDao().insert(PlaceEntity(latitude = 35.0, longitude = 139.0))
    placeB = database.placeDao().insert(PlaceEntity(latitude = 35.1, longitude = 139.1))
  }

  @After
  fun tearDown() {
    database.close()
  }

  private suspend fun newTrackWithStops(): TrackId = kit.unitOfWork.run {
    val track = Track.start(t0)
    track.addStop(PlaceId(placeA), StayPeriod(at(10), at(20)), Note.of("a"), t0)
    track.addStop(PlaceId(placeB), StayPeriod(at(30), at(40)), null, t0)
    save(kit.tracks, track)
  }

  private suspend fun loaded(id: TrackId): Track? = kit.unitOfWork.run { load(kit.tracks, id) }

  private suspend fun stopRows(id: TrackId): List<StopEntity> = database.stopDao().getByTrack(id.value).sortedBy { it.id }

  @Test
  fun newTrack_isInsertedWithItsStops_andReadsBack() = runTest {
    val id = newTrackWithStops()

    val track = loaded(id)!!
    assertTrue(track.recording)
    assertEquals(t0, track.startTime)
    assertEquals(listOf(PlaceId(placeA), PlaceId(placeB)), track.stops.map { it.placeId })
    assertEquals(StayPeriod(at(10), at(20)), track.stops[0].period)
    assertEquals("a", track.stops[0].note?.value)
    assertEquals(2, stopRows(id).size)
  }

  @Test
  fun save_writesOnlyTheDifference_keepingIdsOfUntouchedStops() = runTest {
    val id = newTrackWithStops()
    val before = stopRows(id)

    kit.unitOfWork.run {
      val track = load(kit.tracks, id)!!
      track.rename("鎌倉", at(50))
      track.changeStopPeriod(StopId(before[1].id), StayPeriod(at(30), at(45)))
      track.removeStops(listOf(StopId(before[0].id)))
      track.addStop(PlaceId(placeA), StayPeriod(at(60), at(70)), null, at(50))
      save(kit.tracks, track)
    }

    val rows = stopRows(id)
    assertEquals(2, rows.size)
    assertEquals("直した立ち寄りは同じ id のまま", before[1].id, rows[0].id)
    assertEquals(Date.from(at(45)), rows[0].departureTime)
    assertFalse("消した立ち寄りは無い", rows.any { it.id == before[0].id })
    assertEquals(Date.from(at(60)), rows[1].arrivalTime)
    assertEquals("鎌倉", database.gpsTrackDao().getTrackById(id.value)?.name)
  }

  @Test
  fun undoDeletingTrack_bringsTrackAndStopsBackWithOriginalIds() = runTest {
    val id = newTrackWithStops()
    val trackRow = database.gpsTrackDao().getTrackById(id.value)
    val rows = stopRows(id)

    val deleted = kit.unitOfWork.runUndoable {
      val track = load(kit.tracks, id)!!
      track.delete()
      delete(kit.tracks, track)
    }
    assertNull(database.gpsTrackDao().getTrackById(id.value))
    assertTrue("立ち寄りは CASCADE で消える", stopRows(id).isEmpty())

    assertTrue(kit.unitOfWork.undo(deleted.undoToken))

    assertEquals(trackRow, database.gpsTrackDao().getTrackById(id.value))
    assertEquals(rows, stopRows(id))
  }

  @Test
  fun departureBeforeArrival_inOldRows_isReadAsZeroLengthStay() = runTest {
    val id = newTrackWithStops()
    val row = stopRows(id).first()
    // 古い版・読み込んだデータの逆転した行（今の道では作れない）。
    database.stopDao().insert(row.copy(id = 0, arrivalTime = Date.from(at(100)), departureTime = Date.from(at(90))))

    val stop = loaded(id)!!.stops.last()

    assertEquals(StayPeriod(at(100), at(100)), stop.period)
  }

  @Test
  fun renameAndDistanceBakeAndFinish_atTheSameTime_keepAllValues() = runTest {
    // 記録を止めた後の補正（距離の焼き込み）と名前の変更・記録の終わりが重なっても、どれも経路の集約を Unit of Work のロックの中で
    // 読み書きするので、互いの値を上書きしない（→ #365）。
    val recording = TrackRecordingUseCase(kit.unitOfWork, kit.tracks, kit.clock)
    val edit = TrackEditUseCase(kit.unitOfWork, kit.tracks, mockk(relaxed = true), kit.clock)
    val id = recording.start()

    listOf(
      async { recording.finish(id, Date.from(at(90))) },
      async { recording.bakeDistance(id, 1234.5) },
      async { edit.rename(id, "鎌倉") },
      async { edit.setFavorite(id, true) },
    ).awaitAll()

    val row = database.gpsTrackDao().getTrackById(id)!!
    assertFalse(row.isActive)
    assertEquals(Date.from(at(90)), row.endTime)
    assertEquals(1234.5, row.totalDistanceMeters!!, 0.0)
    assertEquals("鎌倉", row.name)
    assertTrue(row.isFavorite)
  }
}
