package com.pathly.domain.usecase

import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.testTrack
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

/**
 * 手動での立ち寄り追加を検証する。
 *
 * この判断はもともと TrackingScreen と TrackDetailScreen の Composable に重複しており
 * テストが無かった。集約したのでここで2画面分をまとめて守る。
 */
class AddManualStopUseCaseTest {

  private val placeRepository = mockk<PlaceRepository>(relaxed = true)

  /** 場所を決める道（ここでは呼ばれ方だけを見る）。 */
  private val stopPlaces = mockk<StopPlaces>(relaxed = true)

  /** 経路 1 を置いた経路の集約。足した立ち寄りには id 100 から振られる。 */
  private val tracks = FakeTrackRepository().apply { put(testTrack(id = 1L, recording = true)) }
  private val useCase = AddManualStopUseCase(
    placeRepository,
    testUnitOfWork(),
    tracks,
    stopPlaces,
    Clock.fixed(Instant.parse("2026-05-01T00:00:00Z"), ZoneOffset.UTC),
  )

  private val arrival = Date(1_000L)
  private val departure = Date(2_000L)

  @Before
  fun setup() {
    coEvery { stopPlaces.placeForManualStop(any(), any(), any(), any(), any(), any()) } returns PlaceId(55L)
  }

  @Test
  fun `POIなら近接確認せず施設同定で追加する`() = runTest {
    val result = useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = "カフェ",
      googlePlaceId = "gp-1",
      isShownOnMap = { false },
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(100L), result)
    coVerify(exactly = 0) { placeRepository.findNearbyPlaces(any(), any()) }
    coVerify { stopPlaces.placeForManualStop(35.0, 139.0, "カフェ", "gp-1", null, false) }
  }

  @Test
  fun `近くの既存が地図に見えていれば近接確認しない`() = runTest {
    val nearby = RegisteredPlace(placeId = 5L, name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeRepository.findNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      googlePlaceId = null,
      isShownOnMap = { true },
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(100L), result)
  }

  @Test
  fun `地図の空き地点を指したら見えている既存が近くにあっても別の場所として足す`() = runTest {
    // #171: 施設の別の入口・隣の駐車場などを、近くの登録済みの場所とは別に足せるように。
    val nearby = RegisteredPlace(placeId = 5L, name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeRepository.findNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0001,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      googlePlaceId = null,
      isShownOnMap = { true },
      pointedOnMap = true,
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(100L), result)
    coVerify { stopPlaces.placeForManualStop(35.0001, 139.0, null, null, null, true) }
  }

  @Test
  fun `今ここでの追加はこれまでどおり近くの既存の場所に寄せる`() = runTest {
    // 現在地は GPS の誤差があるので、自動検出の立ち寄りと同じく 30m の座標同定に任せる。
    coEvery { placeRepository.findNearbyPlaces(any(), any()) } returns emptyList()

    useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      googlePlaceId = null,
      isShownOnMap = { true },
      pointedOnMap = false,
    )

    coVerify { stopPlaces.placeForManualStop(35.0, 139.0, null, null, null, false) }
  }

  @Test
  fun `地図の空き地点でも施設を選んだら施設の同一性で同定する`() = runTest {
    useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = "カフェ",
      googlePlaceId = "gp-1",
      isShownOnMap = { true },
      pointedOnMap = true,
    )

    coVerify { stopPlaces.placeForManualStop(35.0, 139.0, "カフェ", "gp-1", null, false) }
  }

  @Test
  fun `地図の絞り込みで隠れた既存が近くにあれば確認を返す`() = runTest {
    // 最寄りは見えている。2 番目に近いものが絞り込みで隠れている。
    val visible = RegisteredPlace(placeId = 5L, name = "見えている店", latitude = 35.0, longitude = 139.0, isWishlisted = true)
    val hidden = RegisteredPlace(placeId = 6L, name = "隠れた店", latitude = 35.0001, longitude = 139.0)
    coEvery { placeRepository.findNearbyPlaces(any(), any()) } returns listOf(visible, hidden)

    val result = useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      googlePlaceId = null,
      isShownOnMap = { it.isWishlisted },
    )

    assertEquals(AddManualStopUseCase.AddResult.NearbyFound(hidden), result)
  }

  @Test
  fun `近くに既存があれば追加せず確認を返す`() = runTest {
    val nearby = RegisteredPlace(placeId = 5L, name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeRepository.findNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      googlePlaceId = null,
      isShownOnMap = { false },
    )

    assertEquals(AddManualStopUseCase.AddResult.NearbyFound(nearby), result)
    // ユーザーが選ぶまで追加しない。
    assertTrue(tracks.stopsOf(1L).isEmpty())
    coVerify(exactly = 0) { stopPlaces.placeForManualStop(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `近くに既存が無ければそのまま追加する`() = runTest {
    coEvery { placeRepository.findNearbyPlaces(any(), any()) } returns emptyList()

    val result = useCase.addWithNearbyCheck(
      trackId = 1L,
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = "名無し",
      googlePlaceId = null,
      isShownOnMap = { false },
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(100L), result)
    // 座標同定に任せる（近くに何も無いので相乗りする相手もいない）。
    coVerify { stopPlaces.placeForManualStop(35.0, 139.0, "名無し", null, null, false) }
  }

  @Test
  fun `新規で追加を選んだら座標同定せず必ず新しい場所を作る`() = runTest {
    useCase.addAsNew(1L, 35.0, 139.0, arrival, departure, "新しい場所")

    coVerify { stopPlaces.placeForManualStop(35.0, 139.0, "新しい場所", null, null, true) }
  }

  @Test
  fun `紐付けを選んだら既存の場所へ訪問だけ足す`() = runTest {
    val result = useCase.addForExistingPlace(1L, placeId = 9L, arrivalTime = arrival, departureTime = departure)

    assertEquals(AddManualStopUseCase.AddResult.Added(100L), result)
    val stop = tracks.stopsOf(1L).single()
    assertEquals(PlaceId(9L), stop.placeId)
    assertEquals(StayPeriod.of(arrival, departure), stop.period)
    // 新しい場所は作らない。
    coVerify(exactly = 0) { stopPlaces.placeForManualStop(any(), any(), any(), any(), any(), any()) }
  }
}
