package com.pathly.domain.usecase

import com.pathly.domain.place.AllocatedPlace
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityToLink
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlace
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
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

  private val placeQueries = mockk<PlaceQueries>(relaxed = true)

  /** 場所の確保（ここでは呼ばれ方だけを見る。寄せ方は PlaceAllocationTest）。 */
  private val allocation = mockk<PlaceAllocation>()

  /** 経路 1 を置いた経路の集約。足した立ち寄りには id 100 から振られる。 */
  private val tracks = FakeTrackRepository().apply { put(testTrack(id = uuid(1), recording = true)) }

  // 紐付ける既存の場所。
  private val places = FakePlaceRepository().apply { put(testPlace(uuid(9))) }
  private val useCase = AddManualStopUseCase(
    placeQueries,
    testUnitOfWork(),
    tracks,
    places,
    allocation,
    Clock.fixed(Instant.parse("2026-05-01T00:00:00Z"), ZoneOffset.UTC),
    testFacilityResolver(places),
  )

  private val arrival = Date(1_000L)
  private val departure = Date(2_000L)

  @Before
  fun setup() {
    coEvery { allocation.forUser(any(), any(), any(), any(), any(), any()) } returns AllocatedPlace(PlaceId(uuid(55)), created = true)
  }

  @Test
  fun `POIなら近接確認せず施設同定で追加する`() = runTest {
    val result = useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = "カフェ",
      facility = PickedFacility.Confirmed("gp-1", null),
      isShownOnMap = { false },
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(tracks.createdStop()), result)
    coVerify(exactly = 0) { placeQueries.loadNearbyPlaces(any(), any()) }
    coVerify { allocation.forUser(any(), Coordinate(35.0, 139.0), FacilityToLink(FacilityLink("gp-1", null)), PlaceName.of("カフェ"), false, markResolved = true) }
  }

  @Test
  fun `近くの既存が地図に見えていれば近接確認しない`() = runTest {
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      facility = null,
      isShownOnMap = { true },
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(tracks.createdStop()), result)
  }

  @Test
  fun `地図の空き地点を指したら見えている既存が近くにあっても別の場所として足す`() = runTest {
    // #171: 施設の別の入口・隣の駐車場などを、近くの登録済みの場所とは別に足せるように。
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0001,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      facility = null,
      isShownOnMap = { true },
      pointedOnMap = true,
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(tracks.createdStop()), result)
    coVerify { allocation.forUser(any(), Coordinate(35.0001, 139.0), null, null, true, markResolved = true) }
  }

  @Test
  fun `今ここでの追加はこれまでどおり近くの既存の場所に寄せる`() = runTest {
    // 現在地は GPS の誤差があるので、自動検出の立ち寄りと同じく 30m の座標同定に任せる。
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns emptyList()

    useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      facility = null,
      isShownOnMap = { true },
      pointedOnMap = false,
    )

    coVerify { allocation.forUser(any(), Coordinate(35.0, 139.0), null, null, false, markResolved = true) }
  }

  @Test
  fun `地図の空き地点でも施設を選んだら施設の同一性で同定する`() = runTest {
    useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = "カフェ",
      facility = PickedFacility.Confirmed("gp-1", null),
      isShownOnMap = { true },
      pointedOnMap = true,
    )

    coVerify { allocation.forUser(any(), Coordinate(35.0, 139.0), FacilityToLink(FacilityLink("gp-1", null)), PlaceName.of("カフェ"), false, markResolved = true) }
  }

  @Test
  fun `地図の絞り込みで隠れた既存が近くにあれば確認を返す`() = runTest {
    // 最寄りは見えている。2 番目に近いものが絞り込みで隠れている。
    val visible = RegisteredPlace(placeId = uuid(5), name = "見えている店", latitude = 35.0, longitude = 139.0, isWishlisted = true)
    val hidden = RegisteredPlace(placeId = uuid(6), name = "隠れた店", latitude = 35.0001, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(visible, hidden)

    val result = useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      facility = null,
      isShownOnMap = { it.isWishlisted },
    )

    assertEquals(AddManualStopUseCase.AddResult.NearbyFound(hidden), result)
  }

  @Test
  fun `近くに既存があれば追加せず確認を返す`() = runTest {
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = null,
      facility = null,
      isShownOnMap = { false },
    )

    assertEquals(AddManualStopUseCase.AddResult.NearbyFound(nearby), result)
    // ユーザーが選ぶまで追加しない。
    assertTrue(tracks.loadStopsOf(uuid(1)).isEmpty())
    coVerify(exactly = 0) { allocation.forUser(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `近くに既存が無ければそのまま追加する`() = runTest {
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns emptyList()

    val result = useCase.addWithNearbyCheck(
      trackId = uuid(1),
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = arrival,
      departureTime = departure,
      name = "名無し",
      facility = null,
      isShownOnMap = { false },
    )

    assertEquals(AddManualStopUseCase.AddResult.Added(tracks.createdStop()), result)
    // 座標同定に任せる（近くに何も無いので相乗りする相手もいない）。
    coVerify { allocation.forUser(any(), Coordinate(35.0, 139.0), null, PlaceName.of("名無し"), false, markResolved = true) }
  }

  @Test
  fun `新規で追加を選んだら座標同定せず必ず新しい場所を作る`() = runTest {
    useCase.addAsNew(uuid(1), 35.0, 139.0, arrival, departure, "新しい場所")

    coVerify { allocation.forUser(any(), Coordinate(35.0, 139.0), null, PlaceName.of("新しい場所"), true, markResolved = true) }
  }

  @Test
  fun `紐付けを選んだら既存の場所へ訪問だけ足す`() = runTest {
    val result = useCase.addForExistingPlace(uuid(1), placeId = uuid(9), arrivalTime = arrival, departureTime = departure)

    assertEquals(AddManualStopUseCase.AddResult.Added(tracks.createdStop()), result)
    val stop = tracks.loadStopsOf(uuid(1)).single()
    assertEquals(PlaceId(uuid(9)), stop.placeId)
    assertEquals(StayPeriod.of(arrival, departure), stop.period)
    // 新しい場所は作らない。
    coVerify(exactly = 0) { allocation.forUser(any(), any(), any(), any(), any(), any()) }
  }
}
