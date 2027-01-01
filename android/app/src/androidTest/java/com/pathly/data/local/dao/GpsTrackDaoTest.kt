package com.pathly.data.local.dao

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.GpsPointEntity
import com.pathly.data.local.entity.GpsTrackEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

@RunWith(AndroidJUnit4::class)
class GpsTrackDaoTest {

  @get:Rule
  val instantTaskExecutorRule = InstantTaskExecutorRule()

  private lateinit var database: PathlyDatabase
  private lateinit var gpsTrackDao: GpsTrackDao
  private lateinit var gpsPointDao: GpsPointDao

  @Before
  fun setup() {
    database = Room.inMemoryDatabaseBuilder(
      ApplicationProvider.getApplicationContext(),
      PathlyDatabase::class.java,
    )
      .allowMainThreadQueries()
      .build()

    gpsTrackDao = database.gpsTrackDao()
    gpsPointDao = database.gpsPointDao()
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun insertTrackAndRetrieve() = runTest {
    // Given
    val startTime = Date()
    val track = GpsTrackEntity(
      startTime = startTime,
      endTime = null,
      isActive = true,
      createdAt = startTime,
      updatedAt = startTime,
    )

    // When
    val trackId = track.also { gpsTrackDao.insertTrack(it) }.id
    val retrievedTrack = gpsTrackDao.getTrackById(trackId)

    // Then
    assertNotNull("トラックが取得できる", retrievedTrack)
    assertEquals("開始時刻が正しい", startTime.time, retrievedTrack!!.startTime.time)
    assertTrue("アクティブ状態が正しい", retrievedTrack.isActive)
    assertNull("終了時刻がnull", retrievedTrack.endTime)
  }

  @Test
  fun getActiveTrack_noActiveTrack() = runTest {
    // Given - inactive trackのみ
    val track = GpsTrackEntity(
      startTime = Date(),
      endTime = Date(),
      isActive = false,
      createdAt = Date(),
      updatedAt = Date(),
    )
    gpsTrackDao.insertTrack(track)

    // When
    val activeTrack = gpsTrackDao.getActiveTrack()

    // Then
    assertNull("アクティブなトラックなし", activeTrack)
  }

  @Test
  fun getActiveTrack_withActiveTrack() = runTest {
    // Given
    val inactiveTrack = GpsTrackEntity(
      startTime = Date(System.currentTimeMillis() - 2000),
      endTime = Date(),
      isActive = false,
      createdAt = Date(),
      updatedAt = Date(),
    )

    val activeTrack = GpsTrackEntity(
      startTime = Date(),
      endTime = null,
      isActive = true,
      createdAt = Date(),
      updatedAt = Date(),
    )

    gpsTrackDao.insertTrack(inactiveTrack)
    val activeTrackId = activeTrack.also { gpsTrackDao.insertTrack(it) }.id

    // When
    val retrievedActiveTrack = gpsTrackDao.getActiveTrack()

    // Then
    assertNotNull("アクティブなトラックが取得される", retrievedActiveTrack)
    assertEquals("アクティブなトラックのIDが正しい", activeTrackId, retrievedActiveTrack!!.id)
    assertTrue("取得されたトラックがアクティブ", retrievedActiveTrack.isActive)
    assertNull("アクティブなトラックの終了時刻がnull", retrievedActiveTrack.endTime)
  }

  @Test
  fun deleteTrack_removesTrackAndCascadePoints() = runTest {
    // Given
    val track = GpsTrackEntity(
      startTime = Date(),
      endTime = null,
      isActive = false,
      createdAt = Date(),
      updatedAt = Date(),
    )

    val trackId = track.also { gpsTrackDao.insertTrack(it) }.id

    val point = GpsPointEntity(
      trackId = trackId,
      latitude = 35.6762,
      longitude = 139.6503,
      accuracy = 10f,
      timestamp = Date(),
      createdAt = Date(),
    )

    gpsPointDao.insertPoints(listOf(point))

    // Verify track and point exist
    assertNotNull("削除前にトラックが存在", gpsTrackDao.getTrackById(trackId))
    assertEquals("削除前にポイントが存在", 1, gpsPointDao.getPointsByTrackIdSync(trackId).size)

    // When
    database.trackAggregateDao().deleteTrack(trackId)

    // Then
    assertNull("トラックが削除される", gpsTrackDao.getTrackById(trackId))
    assertTrue(
      "関連ポイントも削除される（CASCADE）",
      gpsPointDao.getPointsByTrackIdSync(trackId).isEmpty(),
    )
  }

  @Test
  fun multipleActiveTracks_onlyOneReturned() = runTest {
    // Given - 複数のアクティブなトラック（通常は発生しないが、データ整合性テスト）
    val track1 = GpsTrackEntity(
      startTime = Date(System.currentTimeMillis() - 1000),
      endTime = null,
      isActive = true,
      createdAt = Date(),
      updatedAt = Date(),
    )

    val track2 = GpsTrackEntity(
      startTime = Date(),
      endTime = null,
      isActive = true,
      createdAt = Date(),
      updatedAt = Date(),
    )

    gpsTrackDao.insertTrack(track1)
    val track2Id = track2.also { gpsTrackDao.insertTrack(it) }.id

    // When
    val activeTrack = gpsTrackDao.getActiveTrack()

    // Then
    assertNotNull("アクティブなトラックが取得される", activeTrack)
    // 最新のアクティブなトラックが取得される（ORDER BY startTime DESC LIMIT 1）
    assertEquals("最新のアクティブなトラックが取得される", track2Id, activeTrack!!.id)
  }
}
