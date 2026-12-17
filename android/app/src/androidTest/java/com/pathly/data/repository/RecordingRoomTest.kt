package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.domain.recording.DetectedStay
import com.pathly.domain.recording.ManualStay
import com.pathly.domain.recording.Recording
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.testing.uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 記録中の集約（`recordings`）を本物の Room で確かめる（→ adr/0072）: 保存と読み、Unit of Work の失敗で戻ること、
 * 記録を終える流れ、記録中の滞在が使っている場所を消す・まとめるとき。
 */
@RunWith(AndroidJUnit4::class)
class RecordingRoomTest {

  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    kit = PlaceAggregateTestKit(database)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private suspend fun insertPlace(name: String? = null): Uuid = PlaceEntity(name = name, latitude = 35.0, longitude = 139.0).also { database.placeAggregateDao().insertPlace(it) }.id

  private fun point(lat: Double, lon: Double, timeSec: Long) = GpsPoint(
    id = 0L,
    trackId = uuid(0),
    latitude = lat,
    longitude = lon,
    altitude = null,
    accuracy = 5f,
    speed = null,
    bearing = null,
    timestamp = Date(timeSec * 1000L),
    createdAt = Date(timeSec * 1000L),
  )

  // 50m 圏内に 6 分滞在（末尾まで滞在中）。
  private fun dwell() = (0..12).map { i -> point(35.0 + (i % 2) * 0.0001, 139.0, i * 30L) }

  @Test
  fun saveAndLoad_roundTripsEveryState() = runTest {
    val trackId = kit.recording.start()
    val detected = insertPlace()
    val manual = insertPlace()
    val recording = Recording(
      trackId,
      detectionBoundary = Instant.ofEpochSecond(100),
      detectedStay = DetectedStay(StayPeriod(Instant.ofEpochSecond(200), Instant.ofEpochSecond(400)), Coordinate(35.1, 139.1), PlaceId(detected), visible = true),
      manualStay = ManualStay(
        placeId = PlaceId(manual),
        arrival = Instant.ofEpochSecond(300),
        anchor = Coordinate(35.2, 139.2),
        lastInside = Instant.ofEpochSecond(450),
        createdPlace = true,
        outsideSince = Instant.ofEpochSecond(460),
        note = Note.of("メモ"),
        dismissed = true,
      ),
    )

    kit.unitOfWork.run { save(kit.recordings, recording) }

    val loaded = kit.unitOfWork.run { load(kit.recordings, trackId) }
    assertTrue("読んだ姿が保存した姿と同じ", recording.sameStateAs(checkNotNull(loaded)))
  }

  @Test
  fun failedUnitOfWork_leavesRecordingAsItWas() = runTest {
    val trackId = kit.recording.start()
    val place = insertPlace("売店")

    val error = runCatching {
      kit.unitOfWork.run {
        val recording = checkNotNull(load(kit.recordings, trackId))
        recording.startStay(PlaceId(place), createdPlace = false, anchor = Coordinate(35.0, 139.0), pressedAt = Instant.ofEpochSecond(30))
        save(kit.recordings, recording)
        error("ポリシーの失敗の代わり")
      }
    }.exceptionOrNull()

    assertNotNull(error)
    val stored = checkNotNull(database.recordingDao().get(trackId.value))
    assertNull("記録中の集約は書く前のまま", stored.manualPlaceId)
  }

  @Test
  fun renamingPlaceOfStayBeingRecorded_updatesTheCurrentStopAtOnce() = runBlocking {
    val trackId = kit.recording.start()
    kit.recording.record(trackId, dwell())
    val placeId = checkNotNull(kit.recordingQueries.observeCurrentStop().first()).place.id

    // 見張っている間に名前を変える（書き込み側から押し込まなくても流し直すこと）。
    val subscribed = CompletableDeferred<Unit>()
    val renamed = async {
      kit.recordingQueries.observeCurrentStop()
        .onStart { subscribed.complete(Unit) }
        .first { it?.place?.displayName == "駅前のカフェ" }
    }
    subscribed.await()
    database.placeDao().updateName(placeId, "駅前のカフェ", Date())

    val stop = withTimeout(5_000) { renamed.await() }
    assertEquals(placeId, stop?.place?.id)
  }

  @Test
  fun recordAndFinish_addsTheStop_thenClosesTheTrack_andDropsTheRecording() = runTest {
    val trackId = kit.recording.start()

    kit.recording.record(trackId, dwell())
    val stay = kit.recordingQueries.observeCurrentStop().first()
    assertNotNull("滞在中は立ち寄り中として見せる", stay)
    assertTrue("滞在中は立ち寄りを保存しない", database.stopDao().getByTrack(trackId.value).isEmpty())

    val finished = kit.recording.finish(trackId, Instant.ofEpochSecond(600))

    assertEquals(trackId, finished?.trackId)
    val track = checkNotNull(database.gpsTrackDao().getTrackById(trackId.value))
    assertFalse(track.isActive)
    assertNotNull(track.totalDistanceMeters)
    val stop = database.stopDao().getByTrack(trackId.value).single()
    assertEquals("滞在中に確保した場所をそのまま使う", stay!!.place.id, stop.placeId)
    assertNull(database.recordingDao().get(trackId.value))
    assertEquals(13, database.smoothedPointDao().countByTrack(trackId.value))
  }

  @Test
  fun deletingPlaceHeldByStayBeingRecorded_isRefused() = runTest {
    val trackId = kit.recording.start()
    val place = insertPlace("売店")
    kit.unitOfWork.run {
      val recording = checkNotNull(load(kit.recordings, trackId))
      recording.startStay(PlaceId(place), createdPlace = false, anchor = Coordinate(35.0, 139.0), pressedAt = Instant.ofEpochSecond(30))
      save(kit.recordings, recording)
    }

    assertEquals(DeletePlaceUseCase.Result.HasStops, kit.deletePlace.delete(place))
    assertNotNull(database.placeDao().getById(place))
  }

  @Test
  fun mergingPlaceHeldByStayBeingRecorded_repointsTheStay_andUndoRestoresIt() = runTest {
    val trackId = kit.recording.start()
    val into = insertPlace("本店")
    val from = insertPlace("売店")
    kit.unitOfWork.run {
      val recording = checkNotNull(load(kit.recordings, trackId))
      recording.startStay(PlaceId(from), createdPlace = false, anchor = Coordinate(35.0, 139.0), pressedAt = Instant.ofEpochSecond(30))
      save(kit.recordings, recording)
    }

    val token = checkNotNull(kit.mergePlaces.merge(from, into))

    assertEquals(into, database.recordingDao().get(trackId.value)?.manualPlaceId)
    assertNull(database.placeDao().getById(from))

    assertTrue(kit.mergePlaces.undo(token))
    assertEquals("取り消すと控えで戻る", from, database.recordingDao().get(trackId.value)?.manualPlaceId)
  }

  @Test
  fun deletingTrackBeingRecorded_dropsTheRecording() = runTest {
    val trackId = kit.recording.start()

    kit.trackEdit.delete(trackId.value)

    assertNull(database.gpsTrackDao().getTrackById(trackId.value))
    assertNull(database.recordingDao().get(trackId.value))
  }
}
