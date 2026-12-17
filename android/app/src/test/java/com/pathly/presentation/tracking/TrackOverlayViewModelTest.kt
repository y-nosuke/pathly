package com.pathly.presentation.tracking

import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.GpsPoint
import com.pathly.testing.n
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class)
class TrackOverlayViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val repository = mockk<TrackQueries>()
  private val stopQueries = mockk<StopQueries>()
  private lateinit var viewModel: TrackOverlayViewModel

  private val bounds = GeoBounds(south = 35.67, west = 139.75, north = 35.69, east = 139.78)

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    coEvery { stopQueries.observeStopsOfTrack(any()) } returns flowOf(emptyList())
    viewModel = TrackOverlayViewModel(repository, stopQueries).also { it.computeDispatcher = testDispatcher }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun track(id: Uuid, name: String? = null) = TrackView(
    id = id,
    startTime = Date(id.n * 1000),
    endTime = Date(id.n * 1000 + 500),
    isActive = false,
    name = name,
    createdAt = Date(),
    updatedAt = Date(),
  )

  private fun point(i: Int) = GpsPoint(
    id = i.toLong(),
    trackId = uuid(1),
    latitude = 35.68 + i * 0.0001,
    longitude = 139.76,
    altitude = null,
    accuracy = 5f,
    speed = null,
    bearing = null,
    timestamp = Date(1000L + i * 1000L),
    createdAt = Date(),
  )

  @Test
  fun `探すと_範囲に入る経路だけを新しい順のまま一覧に出す`() = runTest {
    coEvery { repository.loadFinishedTrackIdsIn(bounds) } returns setOf(uuid(3), uuid(1))
    coEvery { repository.observeTracks() } returns flowOf(listOf(track(uuid(3)), track(uuid(2)), track(uuid(1))))

    viewModel.search(bounds)
    assertTrue("探している間は読み込み中", viewModel.uiState.value.isSearching && viewModel.uiState.value.hasSearched)
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isSearching)
    assertEquals(listOf(uuid(3), uuid(1)), state.inRange.map { it.id })
  }

  @Test
  fun `選ぶと_空いている色を割り当てて線を読み込む`() = runTest {
    val points = (0 until 5).map(::point)
    coEvery { repository.loadDisplaySegments(uuid(1)) } returns listOf(points)
    coEvery { repository.loadDisplaySegments(uuid(2)) } returns listOf(points)

    viewModel.toggle(track(uuid(1)))
    viewModel.toggle(track(uuid(2)))
    testDispatcher.scheduler.advanceUntilIdle()

    val selected = viewModel.uiState.value.selected
    assertEquals(listOf(0, 1), selected.map { it.colorIndex })
    assertTrue("線の点を読み込む", selected.all { it.segments.isNotEmpty() })
  }

  @Test
  fun `外すと_その色が空き_次に選んだ経路が使う`() = runTest {
    coEvery { repository.loadDisplaySegments(any()) } returns listOf(listOf(point(0), point(1)))

    viewModel.toggle(track(uuid(1)))
    viewModel.toggle(track(uuid(2)))
    viewModel.toggle(track(uuid(1))) // 外す
    viewModel.toggle(track(uuid(3)))
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf(uuid(2), uuid(3)), state.selected.map { it.track.id })
    assertEquals(0, state.selected.colorIndexOf(uuid(3)))
    assertEquals(1, state.selected.colorIndexOf(uuid(2)))
  }

  @Test
  fun `上限まで選ぶと_それ以上は足さない`() = runTest {
    coEvery { repository.loadDisplaySegments(any()) } returns listOf(listOf(point(0), point(1)))

    (1L..(TRACK_OVERLAY_MAX + 1).toLong()).forEach { viewModel.toggle(track(uuid(it))) }
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(TRACK_OVERLAY_MAX, state.selected.size)
    assertFalse(state.selected.canSelectMore())
    assertNull(state.selected.colorIndexOf(uuid(TRACK_OVERLAY_MAX + 1)))
  }

  @Test
  fun `探し直すと_消された経路は選びから外れ_範囲の外の経路は残る`() = runTest {
    coEvery { repository.loadDisplaySegments(any()) } returns listOf(listOf(point(0), point(1)))
    viewModel.toggle(track(uuid(1)))
    viewModel.toggle(track(uuid(2)))
    testDispatcher.scheduler.advanceUntilIdle()

    // 経路 2 は消された。経路 1 は残っているが、今回の範囲には入らない。
    coEvery { repository.loadFinishedTrackIdsIn(bounds) } returns setOf(uuid(5))
    coEvery { repository.observeTracks() } returns flowOf(listOf(track(uuid(5)), track(uuid(1), name = "名前を付けた")))
    viewModel.search(bounds)
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf(uuid(1)), state.selected.map { it.track.id })
    assertEquals("名前は今の値に揃える", "名前を付けた", state.selected.single().track.name)
    assertEquals(listOf(uuid(1)), state.selected.outsideOf(state.inRange).map { it.id })
  }

  @Test
  fun `読めなかった経路は選びから外す`() = runTest {
    coEvery { repository.loadDisplaySegments(uuid(1)) } returns null

    viewModel.toggle(track(uuid(1)))
    testDispatcher.scheduler.advanceUntilIdle()

    assertTrue(viewModel.uiState.value.selected.isEmpty())
  }

  @Test
  fun `選んだ経路の立ち寄りも読み込む`() = runTest {
    val place = mockk<PlaceView>(relaxed = true)
    val stop = StopView(id = uuid(7), place = place, trackId = uuid(1), arrivalTime = Date(1000), departureTime = Date(2000))
    coEvery { repository.loadDisplaySegments(uuid(1)) } returns listOf(listOf(point(0), point(1)))
    coEvery { stopQueries.observeStopsOfTrack(uuid(1)) } returns flowOf(listOf(stop))

    viewModel.toggle(track(uuid(1)))
    testDispatcher.scheduler.advanceUntilIdle()

    assertEquals(listOf(uuid(7)), viewModel.uiState.value.selected.single().stops.map { it.id })
  }

  @Test
  fun `探すのに失敗したら_一覧に知らせる`() = runTest {
    coEvery { repository.loadFinishedTrackIdsIn(bounds) } throws IllegalStateException("db")

    viewModel.search(bounds)
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isSearching)
    assertEquals("経路を探せませんでした", state.errorMessage)
  }

  @Test
  fun `全体を見る_まだ重ねていない経路は重ねてから寄せる合図を出す`() = runTest {
    coEvery { repository.loadDisplaySegments(uuid(1)) } returns listOf(listOf(point(0), point(3)))

    viewModel.focus(track(uuid(1)))
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf(uuid(1)), state.selected.map { it.track.id })
    assertEquals(uuid(1), state.focusRequest?.trackId)
    val overlay = state.selected.single()
    assertTrue(overlay.isLoaded)
    assertEquals(point(0).latitude, overlay.bounds!!.south, 1e-9)
    assertEquals(point(3).latitude, overlay.bounds!!.north, 1e-9)

    viewModel.consumeFocus()
    assertNull(viewModel.uiState.value.focusRequest)
  }

  @Test
  fun `全体を見る_重ねている経路は外さずに合図だけ出す`() = runTest {
    coEvery { repository.loadDisplaySegments(any()) } returns listOf(listOf(point(0), point(1)))
    viewModel.toggle(track(uuid(1)))
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.focus(track(uuid(1)))
    val first = viewModel.uiState.value.focusRequest
    viewModel.focus(track(uuid(1)))

    val state = viewModel.uiState.value
    assertEquals(1, state.selected.size)
    assertTrue("押し直しても効くよう合図が変わる", first != state.focusRequest)
  }

  @Test
  fun `全体を見る_上限で重ねられないときは何もしない`() = runTest {
    coEvery { repository.loadDisplaySegments(any()) } returns listOf(listOf(point(0), point(1)))
    (1L..TRACK_OVERLAY_MAX.toLong()).forEach { viewModel.toggle(track(uuid(it))) }

    viewModel.focus(track(uuid(99)))

    assertNull(viewModel.uiState.value.focusRequest)
  }
}
