package com.pathly.data.repository

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.pathly.data.local.dao.GpsPointDao
import com.pathly.data.local.dao.GpsTrackDao
import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.entity.GpsPointEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.TrackListRow
import com.pathly.data.local.entity.TrackStopCategory
import com.pathly.data.local.entity.TrackStopCount
import com.pathly.data.local.entity.TrackStopRegion
import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GpsPoint
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class)
class RoomTrackQueriesTest {

  @get:Rule
  val instantTaskExecutorRule = InstantTaskExecutorRule()

  private val testDispatcher = StandardTestDispatcher()
  private val mockGpsTrackDao = mockk<GpsTrackDao>(relaxed = true)
  private val mockGpsPointDao = mockk<GpsPointDao>(relaxed = true)
  private val mockSmoothedPointDao = mockk<SmoothedPointDao>(relaxed = true)
  private val mockStopDao = mockk<StopDao>(relaxed = true)

  private lateinit var repository: RoomTrackQueries

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    // observeTracks は tracks と立ち寄り件数・業種を combine する。どれかが emit しないと combine が
    // 一度も流れないため、既定は空を返しておく（件数・業種のテストでは上書きする）。
    every { mockStopDao.observeStopCountsByTrack() } returns flowOf(emptyList())
    every { mockStopDao.observeStopCategoriesByTrack() } returns flowOf(emptyList())
    every { mockStopDao.observeStopRegionsByTrack() } returns flowOf(emptyList())
    repository = RoomTrackQueries(
      mockGpsTrackDao,
      mockGpsPointDao,
      mockSmoothedPointDao,
      mockStopDao,
    )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `observeTracks_空のリスト_空のFlowを返す`() = runTest {
    // Given
    coEvery { mockGpsTrackDao.getTrackListRows() } returns flowOf(emptyList())

    // When
    val result = repository.observeTracks().first()

    // Then
    assertTrue("空のリストが返される", result.isEmpty())
  }

  @Test
  fun `observeTracks_複数のトラック_変換されたTrackViewリストを返す`() = runTest {
    // Given
    val trackEntity1 = createGpsTrackEntity(id = uuid(1), isActive = false)
    val trackEntity2 = createGpsTrackEntity(id = uuid(2), isActive = true)

    // 一覧は点をロードせず、件数だけを集計で受け取る。
    val rows = listOf(
      TrackListRow(trackEntity1, pointCount = 2),
      TrackListRow(trackEntity2, pointCount = 1),
    )

    coEvery { mockGpsTrackDao.getTrackListRows() } returns flowOf(rows)

    // When
    val result = repository.observeTracks().first()

    // Then
    assertEquals("トラック数が正しい", 2, result.size)

    val track1 = result[0]
    assertEquals("Track1のIDが正しい", uuid(1), track1.id)
    assertEquals("Track1がinactive", false, track1.isActive)
    assertEquals("Track1のpoint数が正しい", 2, track1.pointCount)
    assertTrue("一覧は点そのものをロードしない", track1.points.isEmpty())

    val track2 = result[1]
    assertEquals("Track2のIDが正しい", uuid(2), track2.id)
    assertEquals("Track2がactive", true, track2.isActive)
    assertEquals("Track2のpoint数が正しい", 1, track2.pointCount)
  }

  @Test
  fun `loadTrack_存在するトラック_変換されたTrackViewを返す`() = runTest {
    // Given
    val trackId = uuid(1)
    val trackEntity = createGpsTrackEntity(id = trackId, isActive = false)
    val pointEntities = listOf(
      createGpsPointEntity(
        id = 1L,
        trackId = trackId,
        latitude = 35.6762,
        longitude = 139.6503,
      ),
    )

    coEvery { mockGpsTrackDao.getTrackById(trackId) } returns trackEntity
    coEvery { mockGpsPointDao.getPointsByTrackIdSync(trackId) } returns pointEntities

    // When
    val result = repository.loadTrack(trackId)

    // Then
    assertNotNull("トラックが見つかる", result)
    assertEquals("IDが正しい", trackId, result!!.id)
    assertEquals("Point数が正しい", 1, result.points.size)
    assertEquals("Pointの緯度が正しい", 35.6762, result.points[0].latitude, 0.0001)
  }

  @Test
  fun `loadTrack_存在しないトラック_nullを返す`() = runTest {
    // Given
    val trackId = uuid(999)
    coEvery { mockGpsTrackDao.getTrackById(trackId) } returns null

    // When
    val result = repository.loadTrack(trackId)

    // Then
    assertNull("nullが返される", result)
    coVerify(exactly = 0) { mockGpsPointDao.getPointsByTrackIdSync(any()) }
  }

  @Test
  fun `loadActiveTrack_アクティブなトラックが存在_変換されたTrackViewを返す`() = runTest {
    // Given
    val trackEntity = createGpsTrackEntity(id = uuid(1), isActive = true)
    val pointEntities = listOf(
      createGpsPointEntity(id = 1L, trackId = uuid(1), latitude = 35.6762, longitude = 139.6503),
    )

    coEvery { mockGpsTrackDao.getActiveTrack() } returns trackEntity
    coEvery { mockGpsPointDao.getPointsByTrackIdSync(uuid(1)) } returns pointEntities

    // When
    val result = repository.loadActiveTrack()

    // Then
    assertNotNull("アクティブなトラックが見つかる", result)
    assertEquals("IDが正しい", uuid(1), result!!.id)
    assertTrue("アクティブ状態が正しい", result.isActive)
    assertEquals("Point数が正しい", 1, result.points.size)
  }

  @Test
  fun `loadActiveTrack_アクティブなトラックが存在しない_nullを返す`() = runTest {
    // Given
    coEvery { mockGpsTrackDao.getActiveTrack() } returns null

    // When
    val result = repository.loadActiveTrack()

    // Then
    assertNull("nullが返される", result)
    coVerify(exactly = 0) { mockGpsPointDao.getPointsByTrackIdSync(any()) }
  }

  @Test
  fun `observeTracks_立ち寄り件数がstopCountに反映される`() = runTest {
    // Given
    val trackEntity1 = createGpsTrackEntity(id = uuid(1), isActive = false)
    val trackEntity2 = createGpsTrackEntity(id = uuid(2), isActive = false)
    val rows = listOf(
      TrackListRow(trackEntity1, pointCount = 0),
      TrackListRow(trackEntity2, pointCount = 0),
    )
    coEvery { mockGpsTrackDao.getTrackListRows() } returns flowOf(rows)
    // track1 は 3件、track2 は集計に出てこない（=0件）。
    every { mockStopDao.observeStopCountsByTrack() } returns flowOf(
      listOf(TrackStopCount(trackId = uuid(1), count = 3)),
    )

    // When
    val result = repository.observeTracks().first()

    // Then
    assertEquals("track1の立ち寄り件数", 3, result.first { it.id == uuid(1) }.stopCount)
    assertEquals("track2は集計に無いので0件", 0, result.first { it.id == uuid(2) }.stopCount)
  }

  @Test
  fun `observeTracks_立ち寄った場所の業種がstopCategoriesに反映される`() = runTest {
    // Given
    val rows = listOf(
      TrackListRow(createGpsTrackEntity(id = uuid(1), isActive = false), pointCount = 0),
      TrackListRow(createGpsTrackEntity(id = uuid(2), isActive = false), pointCount = 0),
    )
    coEvery { mockGpsTrackDao.getTrackListRows() } returns flowOf(rows)
    // track1 はカフェ 2 か所（どちらもカフェにまとまる）と施設情報の無い場所に立ち寄った。track2 は立ち寄りなし。
    every { mockStopDao.observeStopCategoriesByTrack() } returns flowOf(
      listOf(
        TrackStopCategory(trackId = uuid(1), hasGoogleInfo = true, categoryCode = "cafe"),
        TrackStopCategory(trackId = uuid(1), hasGoogleInfo = true, categoryCode = "coffee_shop"),
        TrackStopCategory(trackId = uuid(1), hasGoogleInfo = false, categoryCode = null),
      ),
    )

    // When
    val result = repository.observeTracks().first()

    // Then
    assertEquals(
      setOf(PlaceCategoryFacet.CAFE, PlaceCategoryFacet.UNCATEGORIZED),
      result.first { it.id == uuid(1) }.stopCategories,
    )
    assertEquals(emptySet<PlaceCategoryFacet>(), result.first { it.id == uuid(2) }.stopCategories)
  }

  @Test
  fun `observeTracks_立ち寄った場所の地域がstopRegionsに反映される`() = runTest {
    // Given
    val rows = listOf(
      TrackListRow(createGpsTrackEntity(id = uuid(1), isActive = false), pointCount = 0),
      TrackListRow(createGpsTrackEntity(id = uuid(2), isActive = false), pointCount = 0),
    )
    coEvery { mockGpsTrackDao.getTrackListRows() } returns flowOf(rows)
    // track1 は東京と、地域をまだ引いていない場所に立ち寄った。track2 は立ち寄りなし。
    every { mockStopDao.observeStopRegionsByTrack() } returns flowOf(
      listOf(
        TrackStopRegion(trackId = uuid(1), countryCode = "JP", prefecture = "東京都", city = "千代田区"),
        TrackStopRegion(trackId = uuid(1), countryCode = null, prefecture = null, city = null),
      ),
    )

    // When
    val result = repository.observeTracks().first()

    // Then
    assertEquals(
      setOf(PlaceRegion("JP", "東京都", "千代田区"), PlaceRegion.UNKNOWN),
      result.first { it.id == uuid(1) }.stopRegions,
    )
    assertEquals(emptySet<PlaceRegion>(), result.first { it.id == uuid(2) }.stopRegions)
  }

  @Test
  fun `Entity変換_GpsTrackEntity_正しくTrackViewに変換される`() = runTest {
    // Given
    val startTime = Date()
    val endTime = Date()
    val createdAt = Date()
    val updatedAt = Date()

    val trackEntity = GpsTrackEntity(
      id = uuid(1),
      startTime = startTime,
      endTime = endTime,
      isActive = false,
      createdAt = createdAt,
      updatedAt = updatedAt,
    )
    val points = listOf(
      GpsPoint(
        id = 1L,
        trackId = uuid(1),
        latitude = 35.6762,
        longitude = 139.6503,
        altitude = 100.0,
        accuracy = 10f,
        speed = 5f,
        bearing = 90f,
        timestamp = Date(),
        createdAt = Date(),
      ),
    )

    coEvery { mockGpsTrackDao.getTrackById(uuid(1)) } returns trackEntity
    coEvery { mockGpsPointDao.getPointsByTrackIdSync(uuid(1)) } returns listOf(
      createGpsPointEntity(id = 1L, trackId = uuid(1), latitude = 35.6762, longitude = 139.6503),
    )

    // When
    val result = repository.loadTrack(uuid(1))

    // Then
    assertNotNull("変換結果が存在する", result)
    with(result!!) {
      assertEquals("IDが正しい", uuid(1), id)
      assertEquals("開始時刻が正しい", startTime, this.startTime)
      assertEquals("終了時刻が正しい", endTime, this.endTime)
      assertEquals("アクティブ状態が正しい", false, isActive)
      assertEquals("作成日時が正しい", createdAt, this.createdAt)
      assertEquals("更新日時が正しい", updatedAt, this.updatedAt)
      assertEquals("Point数が正しい", 1, this.points.size)
    }
  }

  private fun createGpsTrackEntity(
    id: Uuid,
    startTime: Date = Date(),
    endTime: Date? = null,
    isActive: Boolean = false,
    createdAt: Date = Date(),
    updatedAt: Date = Date(),
  ): GpsTrackEntity = GpsTrackEntity(
    id = id,
    startTime = startTime,
    endTime = endTime,
    isActive = isActive,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )

  private fun createGpsPointEntity(
    id: Long,
    trackId: Uuid,
    latitude: Double,
    longitude: Double,
    altitude: Double? = null,
    accuracy: Float = 10f,
    speed: Float? = null,
    bearing: Float? = null,
    timestamp: Date = Date(),
    createdAt: Date = Date(),
  ): GpsPointEntity = GpsPointEntity(
    id = id,
    trackId = trackId,
    latitude = latitude,
    longitude = longitude,
    altitude = altitude,
    accuracy = accuracy,
    speed = speed,
    bearing = bearing,
    timestamp = timestamp,
    createdAt = createdAt,
  )
}
