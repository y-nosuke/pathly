package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityResolution
import com.pathly.domain.place.FakePlaceAllocationQueries
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.FakePlaceStopsQueries
import com.pathly.domain.place.MapPoi
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.Priority
import com.pathly.domain.place.StopFact
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TransactionRunner
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.WriteLock
import com.pathly.testing.saveEdits
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の登録・紐付け・編集の手順を検証する（→ docs/specs/places.md の「行きたい」・adr/0064・adr/0066）。
 *
 * この手順はもともと記録画面・経路詳細・場所タブの3つの ViewModel に重複しており、
 * さらに近接確認の分岐は Composable 側にあったためテストが無かった。ここに集約したので、
 * このテストが3画面分の挙動をまとめて守る。
 *
 * 場所の集約の Repository はメモリの偽物にし、保存した後の場所の姿で確かめる（→ docs/designs/domain-model.md の「テスト」）。
 */
class PlaceEditUseCaseTest {

  private val placeQueries = mockk<PlaceQueries>(relaxed = true)
  private val placeSearch = mockk<PlaceSearch>(relaxed = true)

  /** 登録で作る場所には 100 から id を振る。 */
  private val places = FakePlaceRepository()
  private val stops = FakePlaceStopsQueries()
  private val now = Instant.parse("2026-12-10T03:00:00Z")
  private val clock = Clock.fixed(now, ZoneOffset.UTC)

  // トランザクションに入った回数を数えるだけ（中身はそのまま行う。全部入るか戻るかは実 DB のテストで見る）。
  private var transactionCount = 0
  private val unitOfWork = UnitOfWork(
    lock = object : WriteLock {
      private val mutex = Mutex()
      override suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
    },
    transactions = object : TransactionRunner {
      override suspend fun <T> run(block: suspend () -> T): T {
        transactionCount++
        return block()
      }
    },
    policies = emptySet(),
    outbox = FakeOutbox(),
  )
  private val useCase = PlaceEditUseCase(
    placeQueries,
    placeSearch,
    unitOfWork,
    places,
    testPlaceAllocation(places, clock),
    stops,
    mockk<MergePlacesUseCase>(relaxed = true),
    mockk<DeletePlaceUseCase>(relaxed = true),
    clock,
    PickedFacilityResolver(placeSearch, FakePlaceAllocationQueries(places), unitOfWork, places),
  )

  @Before
  fun setup() {
    coEvery { placeQueries.isFacilityNamed(any()) } returns false
    coEvery { placeSearch.fetch(any()) } returns null
    coEvery { placeQueries.loadPlaceHoldingFacility(any(), any()) } returns null
  }

  // ---- 近接確認つきの登録（もとは Composable に書かれていた分岐） ----

  @Test
  fun `POIなら近接確認せず施設同定で登録する`() = runTest {
    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = "カフェ",
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      facility = PickedFacility.Confirmed("gp-1", null),
      isShownOnMap = { false },
    )

    assertTrue(result is PlaceEditUseCase.RegisterResult.Registered)
    // 施設の同一性で寄せる（施設が無ければ作る）。
    assertEquals(PlaceEditUseCase.RegisterResult.Registered(places.created(), alreadyExisted = false), result)
    assertEquals("gp-1", places[places.created()]?.facility?.googlePlaceId)
    assertEquals("カフェ", places[places.created()]?.name?.value)
    // POI は確認不要なので近くの既存は探さない。
    coVerify(exactly = 0) { placeQueries.loadNearbyPlaces(any(), any()) }
  }

  @Test
  fun `検索結果は取得済みの施設情報をそのまま使い引き直さない`() = runTest {
    val known = PlaceSearchResult(
      googlePlaceId = "gp-1",
      name = "カフェ",
      address = "東京都…",
      category = PlaceCategory("cafe", "カフェ"),
      latitude = 35.0,
      longitude = 139.0,
    )

    useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      facility = PickedFacility.Confirmed("gp-1", null),
      isShownOnMap = { false },
      knownDetails = known,
    )

    // 検索時に取得済みなので、登録でもう一度 Google を引かせない（オフラインでも施設情報が欠けない）。
    coVerify(exactly = 0) { placeSearch.fetch(any()) }
    assertEquals(
      FacilityLink("gp-1", "カフェ", "東京都…", PlaceCategory("cafe", "カフェ"), Coordinate(35.0, 139.0)),
      places[places.created()]?.facility,
    )
    // Google が付けた名前を、自分で付けた名前には書かない。
    assertNull(places[places.created()]?.name)
  }

  @Test
  fun `別の施設の取得済み情報は使わず引き直す`() = runTest {
    val other = PlaceSearchResult("gp-other", "別の店", null, null, 35.0, 139.0)

    useCase.register(35.65, 139.9, null, false, Priority.MEDIUM, false, null, PickedFacility.Confirmed("gp-42", null), forceNewPlace = false, knownDetails = other)

    // 別施設の情報を取り違えて焼き込まない。
    coVerify { placeSearch.fetch("gp-42") }
  }

  @Test
  fun `施設情報が取れなくてもタップ時の施設名は残す`() = runTest {
    useCase.register(35.0, 139.0, null, false, Priority.MEDIUM, false, null, PickedFacility.Confirmed("gp-9", "スタバ"), forceNewPlace = false)

    // 住所・カテゴリは欠けても、タップ時に分かっている名前は残す（未命名にしない）。
    assertEquals(FacilityLink("gp-9", "スタバ"), places[places.created()]?.facility)
    assertNull(places[places.created()]?.name)
  }

  @Test
  fun `施設名がもう分かっている施設は引かない`() = runTest {
    coEvery { placeQueries.isFacilityNamed("gp-1") } returns true

    useCase.register(35.0, 139.0, null, false, Priority.MEDIUM, false, null, PickedFacility.Confirmed("gp-1", null), forceNewPlace = false)

    coVerify(exactly = 0) { placeSearch.fetch(any()) }
  }

  // ---- 地図のアイコンで選んだ施設（ID が API のものと違う → adr/0083） ----

  private val icon = PickedFacility.OnMap("poi-1", "神社")
  private val shrine = PlaceSearchResult("gp-shrine", "神社", "住所", null, 35.0, 139.0)

  private suspend fun registerIcon() = useCase.register(35.0, 139.0, null, false, Priority.MEDIUM, false, null, icon, forceNewPlace = false)

  @Test
  fun `地図のアイコンから登録した施設は_もう一度押すと登録済みと分かり_二重に登録しても増えない`() = runTest {
    coEvery { placeSearch.fetch("poi-1") } returns shrine
    coEvery { placeQueries.loadNamedPlace(any()) } answers { SameFacilityPlace(firstArg(), "神社") }

    val registered = registerIcon()

    assertEquals("保存するのは API の ID", "gp-shrine", places[registered.placeId]?.facility?.googlePlaceId)
    assertEquals(registered.placeId, useCase.findRegistered(icon)?.placeId)
    assertEquals("検索から選んでも同じ場所", registered.placeId, useCase.findRegistered(PickedFacility.Confirmed("gp-shrine", "神社"))?.placeId)
    assertEquals(PlaceEditUseCase.RegisterResult.Registered(registered.placeId, alreadyExisted = true), registerIcon())
    assertEquals(1, places.createdIds.size)
    coVerify(exactly = 1) { placeSearch.fetch("poi-1") }
  }

  @Test
  fun `検索から登録した施設を地図のアイコンで押すと登録済みと分かり_次からは問い合わせない`() = runTest {
    places.put(testPlace(uuid(7), facility = FacilityLink("gp-shrine", "神社")))
    coEvery { placeSearch.fetch("poi-1") } returns shrine
    coEvery { placeQueries.loadNamedPlace(uuid(7)) } returns SameFacilityPlace(uuid(7), "神社")

    assertEquals(uuid(7), useCase.findRegistered(icon)?.placeId)
    assertEquals(uuid(7), useCase.findRegistered(icon)?.placeId)

    coVerify(exactly = 1) { placeSearch.fetch("poi-1") }
  }

  @Test
  fun `通信できないときに地図のアイコンから登録しても_もう一度押すと登録済みと分かる`() = runTest {
    coEvery { placeQueries.loadNamedPlace(any()) } answers { SameFacilityPlace(firstArg(), "神社") }

    val registered = registerIcon()

    val place = checkNotNull(places[registered.placeId])
    assertNull("アイコンの ID を API の ID として保存しない", place.facility)
    assertEquals(listOf(MapPoi("poi-1", "神社")), place.mapPois)
    assertEquals(registered.placeId, useCase.findRegistered(icon)?.placeId)
  }

  @Test
  fun `登録は名前の付いた場所の名前を上書きしない`() = runTest {
    places.put(testPlace(uuid(100), name = "前からの名前"))

    useCase.register(35.0, 139.0, "新しい名前", false, Priority.MEDIUM, false, null, null, forceNewPlace = false)

    assertEquals("前からの名前", places[uuid(100)]?.name?.value)
  }

  @Test
  fun `近くの既存が地図に見えていれば近接確認せず新規で登録する`() = runTest {
    places.put(testPlace(uuid(5), name = "隣の店"))
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      facility = null,
      isShownOnMap = { true },
    )

    // 30m 以内の場所に寄せず、新しく作る。
    assertEquals(PlaceEditUseCase.RegisterResult.Registered(places.created(), alreadyExisted = false), result)
    assertEquals(PlaceId(uuid(5)), places[uuid(5)]?.id)
  }

  @Test
  fun `地図の絞り込みで隠れた既存が近くにあれば登録せず確認を返す`() = runTest {
    // 最寄りは見えている。2 番目に近いものが絞り込みで隠れている。
    val visible = RegisteredPlace(placeId = uuid(5), name = "見えている店", latitude = 35.0, longitude = 139.0, isWishlisted = true)
    val hidden = RegisteredPlace(placeId = uuid(6), name = "隠れた店", latitude = 35.0001, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(visible, hidden)

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      facility = null,
      isShownOnMap = { it.isWishlisted },
    )

    assertEquals(PlaceEditUseCase.RegisterResult.NearbyFound(hidden), result)
    assertTrue("作らない", places.createdIds.isEmpty())
  }

  @Test
  fun `近くに既存があれば登録せず確認を返す`() = runTest {
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      facility = null,
      isShownOnMap = { false },
    )

    assertEquals(PlaceEditUseCase.RegisterResult.NearbyFound(nearby), result)
    // ユーザーが選ぶまで登録しない。
    assertTrue("作らない", places.createdIds.isEmpty())
  }

  @Test
  fun `近くに既存が無ければそのまま新規で登録する`() = runTest {
    coEvery { placeQueries.loadNearbyPlaces(any(), any()) } returns emptyList()

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      facility = null,
      isShownOnMap = { false },
    )

    assertEquals(PlaceEditUseCase.RegisterResult.Registered(places.created(), alreadyExisted = false), result)
  }

  @Test
  fun `行きたいONのときだけ wishlist に入れる`() = runTest {
    useCase.register(35.0, 139.0, null, wishlist = false, Priority.HIGH, visited = false, null, null, forceNewPlace = true)
    assertNull(places[places.created()]?.wish)

    useCase.register(35.0, 139.0, null, wishlist = true, Priority.HIGH, visited = false, null, null, forceNewPlace = true)
    assertEquals(Priority.HIGH, places[places.created(1)]?.wish?.priority)
  }

  @Test
  fun `登録と同時に行きたいと訪問済みを付けられる`() = runTest {
    useCase.register(35.0, 139.0, null, wishlist = true, Priority.LOW, visited = true, "メモ", null, forceNewPlace = true)

    val place = places[places.created()]!!
    assertEquals(Priority.LOW, place.wish?.priority)
    assertEquals(now, place.visitedMarkedAt)
    assertEquals("メモ", place.note?.value)
  }

  // ---- 既存の場所への紐付け ----

  @Test
  fun `紐付けはメモが空なら書き込まない`() = runTest {
    places.put(testPlace(uuid(5)))

    useCase.linkToExisting(placeId = uuid(5), wishlist = false, priority = Priority.MEDIUM, visited = false, memo = "  ")

    assertNull(places[uuid(5)]?.note)
    assertNull(places[uuid(5)]?.wish)
  }

  @Test
  fun `紐付けでメモと行きたいを反映する`() = runTest {
    places.put(testPlace(uuid(5)))

    useCase.linkToExisting(placeId = uuid(5), wishlist = true, priority = Priority.LOW, visited = false, memo = "また来たい")

    assertEquals("また来たい", places[uuid(5)]?.note?.value)
    assertEquals(Priority.LOW, places[uuid(5)]?.wish?.priority)
  }

  // ---- 編集の差分適用 ----

  private val wishedAt = Instant.parse("2026-06-01T00:00:00Z")

  /** 編集部が見せていた場所 [item] と同じ姿の集約を置き、[item] を返す。 */
  private fun given(
    name: String? = "元の名前",
    note: String? = null,
    wishlistId: Uuid? = null,
    priority: Priority? = null,
    markedVisitedAt: Date? = null,
    visitCount: Int = 0,
  ): PlaceListItem {
    places.put(
      testPlace(
        id = uuid(1),
        name = name,
        wish = wishlistId?.let { Wish(it, priority ?: Priority.MEDIUM, wishedAt, wishedAt) },
        visitedMarkedAt = markedVisitedAt?.toInstant(),
      ),
    )
    if (visitCount > 0) {
      stops.stops[PlaceId(uuid(1))] = PlaceStops((1..visitCount).map { StopFact(StopId(uuid(it)), Instant.parse("2026-01-01T00:00:00Z")) })
    }
    return item(name, note, wishlistId, priority, markedVisitedAt, visitCount)
  }

  private fun item(
    name: String? = "元の名前",
    note: String? = null,
    wishlistId: Uuid? = null,
    priority: Priority? = null,
    markedVisitedAt: Date? = null,
    visitCount: Int = 0,
  ) = PlaceListItem(
    place = PlaceView(
      id = uuid(1),
      name = name,
      latitude = 35.0,
      longitude = 139.0,
      note = note,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(),
      updatedAt = Date(),
    ),
    wishlistId = wishlistId,
    priority = priority,
    markedVisitedAt = markedVisitedAt,
    visitCount = visitCount,
  )

  // ---- 手でまとめる ----

  @Test
  fun `まとめる候補は200m以内のほかの場所で自分は含めない`() = runTest {
    val self = PlaceWithDistance(RegisteredPlace(uuid(1), "自分", 35.0, 139.0), 0.0)
    val other = PlaceWithDistance(RegisteredPlace(uuid(2), "隣", 35.0005, 139.0), 55.0)
    coEvery { placeQueries.loadPlacesAround(35.0, 139.0, 200.0) } returns listOf(self, other)

    val candidates = useCase.findMergeCandidates(uuid(1), 35.0, 139.0)

    assertEquals(listOf(uuid(2)), candidates.map { it.place.placeId })
  }

  @Test
  fun `編集_変更が無ければ何も変えない`() = runTest {
    given()
    val before = places[uuid(1)]!!

    useCase.saveEdits(item(), name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false)

    val after = places[uuid(1)]!!
    assertEquals(before.name, after.name)
    assertEquals(before.updatedAt, after.updatedAt)
    assertNull(after.note)
    assertNull(after.wish)
    assertNull(after.visitedMarkedAt)
  }

  @Test
  fun `編集_保存は1つのトランザクションで書く`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "新しい名前", note = "メモ", wishlist = true, priority = Priority.HIGH, visited = true)

    assertEquals(1, transactionCount)
    val place = places[uuid(1)]!!
    assertEquals("新しい名前", place.name?.value)
    assertEquals("メモ", place.note?.value)
    assertEquals(Priority.HIGH, place.wish?.priority)
  }

  @Test
  fun `編集_名前は前後の空白を落とし空なら未命名に戻す`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "   ", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false)

    assertNull(places[uuid(1)]?.name)
  }

  @Test
  fun `編集_行きたいと訪問済みは同時に付けられる`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = true, priority = Priority.HIGH, visited = true)

    assertEquals(Priority.HIGH, places[uuid(1)]?.wish?.priority)
    // 訪問済みは行きたいではなく場所に付く。
    assertEquals(now, places[uuid(1)]?.visitedMarkedAt)
  }

  @Test
  fun `編集_行きたいに入れなくても訪問済みにできる`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = true)

    assertEquals(now, places[uuid(1)]?.visitedMarkedAt)
    assertNull(places[uuid(1)]?.wish)
  }

  @Test
  fun `編集_記録なしで行ったは選んだ日のその日の始まりで行きたいを終える`() = runTest {
    // → docs/specs/places.md の「行ったで終える」・adr/0064
    val day = LocalDate.of(2019, 5, 3)
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true, wishVisit = WishVisit.Unrecorded(day))

    val place = places[uuid(1)]!!
    assertNull(place.wish)
    val fulfillment = place.fulfillments.single()
    assertEquals(WishFulfillmentSource.UNRECORDED, fulfillment.source)
    assertEquals(day.atStartOfDay(ZoneId.systemDefault()).toInstant(), fulfillment.fulfilledAt)
    assertEquals(wishedAt, fulfillment.wishedAt)
    // 立ち寄りの無い場所なので、訪問済みの印も付く。
    assertEquals(now, place.visitedMarkedAt)
  }

  @Test
  fun `編集_記録なしで行ったの前に立ち寄りで終わっていたら訪問済みはふつうに保存する`() = runTest {
    // 編集部は行きたい 9 を見せていたが、保存の前に記録中の立ち寄りでその行きたいが終わっていた（記録なしで行ったは入らない）。
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)
    places.put(testPlace(uuid(1), name = "元の名前"))

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true, wishVisit = WishVisit.Unrecorded(null))

    assertTrue(places[uuid(1)]!!.fulfillments.isEmpty())
    assertEquals(now, places[uuid(1)]?.visitedMarkedAt)
  }

  @Test
  fun `編集_記録なしで行ったの日付が分からなければ日付なしで終え直した優先度で残す`() = runTest {
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.HIGH, visited = true, wishVisit = WishVisit.Unrecorded(null))

    val fulfillment = places[uuid(1)]!!.fulfillments.single()
    assertNull(fulfillment.fulfilledAt)
    assertEquals(Priority.HIGH, fulfillment.priority)
  }

  @Test
  fun `編集_立ち寄りを選んで行ったはその立ち寄りの到着で終え印は付けない`() = runTest {
    // → docs/specs/places.md の「行ったで終える」・adr/0082。立ち寄り uuid(1)・uuid(2) は入れる前（2026/1/1）。
    val item = given(wishlistId = uuid(9), priority = Priority.LOW, visitCount = 2)

    val result = useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.HIGH, visited = true, wishVisit = WishVisit.AtStop(uuid(2)))
    assertFalse(result.visitRefused)

    val place = places[uuid(1)]!!
    assertNull(place.wish)
    val fulfillment = place.fulfillments.single()
    assertEquals(WishFulfillmentSource.CHOSEN_STOP, fulfillment.source)
    assertEquals(StopId(uuid(2)), fulfillment.stopId)
    assertEquals(Instant.parse("2026-01-01T00:00:00Z"), fulfillment.fulfilledAt)
    assertEquals(Priority.HIGH, fulfillment.priority)
    // 立ち寄りのある場所なので、手動の印は付けない。
    assertNull(place.visitedMarkedAt)
  }

  @Test
  fun `編集_選んだ立ち寄りが保存の前に無くなっていたら行きたいのまま`() = runTest {
    val item = given(wishlistId = uuid(9), priority = Priority.LOW, visitCount = 1)

    val result = useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true, wishVisit = WishVisit.AtStop(uuid(7)))

    val place = places[uuid(1)]!!
    assertTrue(place.fulfillments.isEmpty())
    assertEquals(uuid(9), place.wish?.rowId)
    // 終えられなかったことを返す（画面は知らせて、溜めた「行った」を残す）。
    assertTrue(result.visitRefused)
  }

  @Test
  fun `編集_選んだ立ち寄りが無くなり立ち寄りの無い場所になっていても_訪問済みの印は付けない`() = runTest {
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)

    val result = useCase.saveEdits(item, name = "新しい名前", note = "", wishlist = false, priority = Priority.LOW, visited = true, wishVisit = WishVisit.AtStop(uuid(7)))

    assertTrue(result.visitRefused)
    assertNull(places[uuid(1)]?.visitedMarkedAt)
    assertEquals("新しい名前", places[uuid(1)]?.name?.value)
  }

  @Test
  fun `編集_いま行きたいでなければ記録なしで行ったは何もしない`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false, wishVisit = WishVisit.Unrecorded(null))

    assertTrue(places[uuid(1)]!!.fulfillments.isEmpty())
  }

  @Test
  fun `編集_行きたいを外しても訪問済みの印は消さない`() = runTest {
    val marked = Date.from(Instant.parse("2026-02-01T00:00:00Z"))
    val item = given(wishlistId = uuid(9), priority = Priority.LOW, markedVisitedAt = marked)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true)

    assertNull(places[uuid(1)]?.wish)
    assertEquals(marked.toInstant(), places[uuid(1)]?.visitedMarkedAt)
  }

  @Test
  fun `編集_立ち寄り記録があるときは手動の訪問済みを触らない`() = runTest {
    val marked = Date.from(Instant.parse("2026-02-01T00:00:00Z"))
    val item = given(wishlistId = uuid(9), priority = Priority.MEDIUM, markedVisitedAt = marked, visitCount = 3)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = true, priority = Priority.MEDIUM, visited = false)

    assertEquals(marked.toInstant(), places[uuid(1)]?.visitedMarkedAt)
  }

  @Test
  fun `編集_優先度の変更分だけ反映する`() = runTest {
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = true, priority = Priority.HIGH, visited = false)

    val wish = places[uuid(1)]?.wish!!
    assertEquals(Priority.HIGH, wish.priority)
    // 同じ回のまま（入れた日時・行の id は変えない）。
    assertEquals(uuid(9), wish.rowId)
    assertEquals(wishedAt, wish.wishedAt)
  }

  @Test
  fun `編集_見せていた行きたいが立ち寄りで終わっていたら_優先度も外すも何もしない`() = runTest {
    // 編集部は行きたい 9 を見せていたが、その間に立ち寄りで終わり、ほかの画面で入れ直されて今は 10 の回。
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)
    places.put(testPlace(uuid(1), name = "元の名前", wish = Wish(uuid(10), Priority.MEDIUM, now, now)))

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = false)

    // 新しい回を、古い画面の操作で外さない。
    assertEquals(uuid(10), places[uuid(1)]?.wish?.rowId)
  }

  @Test
  fun `編集_行きたいを外しても場所自体は残す`() = runTest {
    val item = given(wishlistId = uuid(9), priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = false)

    assertNull(places[uuid(1)]?.wish)
    assertEquals("元の名前", places[uuid(1)]?.name?.value)
  }

  @Test
  fun `編集_Google紐付けは施設情報を書き名前も直す`() = runTest {
    val item = given()
    val link = PlaceSearchResult(
      googlePlaceId = "gp-9",
      name = "スターバックス",
      address = "東京都",
      category = PlaceCategory("cafe", "カフェ"),
      latitude = 35.1,
      longitude = 139.1,
    )

    val result = useCase.saveEdits(item, name = "新しい名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false, link = link)

    assertFalse(result.linkRefused)
    val place = places[uuid(1)]!!
    assertEquals(FacilityLink("gp-9", "スターバックス", "東京都", PlaceCategory("cafe", "カフェ"), Coordinate(35.1, 139.1)), place.facility)
    // 施設の座標は施設の側に入り、アンカーは動かさない（→ adr/0023）。
    assertEquals(Coordinate(35.0, 139.0), place.anchor)
    assertEquals(now, place.resolution?.resolvedAt)
    assertEquals("新しい名前", place.name?.value)
  }

  @Test
  fun `編集_同じ施設をほかの場所が持っていたら紐付けず確認待ちにして_ほかの編集は保存する`() = runTest {
    // 同じ施設を他の場所が既に持っていたら紐付けない（→ adr/0025）。どの施設とぶつかったかだけを記録する（→ adr/0037）。
    val item = given()
    coEvery { placeQueries.loadPlaceHoldingFacility("gp-42", uuid(1)) } returns SameFacilityPlace(uuid(99), "清瀧神社")
    val link = PlaceSearchResult("gp-42", "清瀧神社", "千葉県浦安市…", null, 35.65, 139.9)

    val result = useCase.saveEdits(item, name = "新しい名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false, link = link)

    assertTrue(result.linkRefused)
    val place = places[uuid(1)]!!
    assertNull(place.facility)
    assertEquals("gp-42", place.resolution?.sameFacilityGooglePlaceId)
    assertFalse(place.resolution!!.keptSeparate)
    assertEquals("新しい名前", place.name?.value)
  }

  // ---- 名前・メモ・訪問済みを 1 つずつ直す ----

  @Test
  fun `名前を変える`() = runTest {
    places.put(testPlace(uuid(1), name = "売店"))

    useCase.rename(uuid(1), "  カフェ  ")

    assertEquals("カフェ", places[uuid(1)]?.name?.value)
    assertEquals(now, places[uuid(1)]?.updatedAt)
  }

  @Test
  fun `メモを空にするとメモなし`() = runTest {
    places.put(testPlace(uuid(1)))
    useCase.editNote(uuid(1), "メモ")
    assertEquals("メモ", places[uuid(1)]?.note?.value)

    useCase.editNote(uuid(1), "  ")

    assertNull(places[uuid(1)]?.note)
  }

  @Test
  fun `立ち寄りのある場所には手動の訪問済みを付けない`() = runTest {
    places.put(testPlace(uuid(1)))
    stops.stops[PlaceId(uuid(1))] = PlaceStops(listOf(StopFact(StopId(uuid(1)), now)))

    useCase.setVisited(uuid(1), true)

    assertNull(places[uuid(1)]?.visitedMarkedAt)
  }

  // ---- 行きたいのワンタップの付け外し ----

  @Test
  fun `行きたい切替_入っていなければ優先度「中」で入れる`() = runTest {
    places.put(testPlace(uuid(1)))

    val result = useCase.toggleWishlist(uuid(1))

    assertEquals(true, result)
    assertEquals(Priority.MEDIUM, places[uuid(1)]?.wish?.priority)
    assertEquals(now, places[uuid(1)]?.wish?.wishedAt)
  }

  @Test
  fun `行きたい切替_入っていれば外し、訪問済みには触らない`() = runTest {
    val marked = Instant.parse("2026-02-01T00:00:00Z")
    places.put(testPlace(uuid(1), wish = Wish(uuid(7), Priority.HIGH, wishedAt, wishedAt), visitedMarkedAt = marked))

    val result = useCase.toggleWishlist(uuid(1))

    assertEquals(false, result)
    assertNull(places[uuid(1)]?.wish)
    assertEquals(marked, places[uuid(1)]?.visitedMarkedAt)
  }

  @Test
  fun `行きたい切替_素早い2回押しは順に処理し、入れて外す`() = runTest {
    places.put(testPlace(uuid(1)))

    val first = async { useCase.toggleWishlist(uuid(1)) }
    val second = async { useCase.toggleWishlist(uuid(1)) }

    // 2 回目は 1 回目が書いた後の姿を読む（Unit of Work のロックで直列になる）。
    assertEquals(true, first.await())
    assertEquals(false, second.await())
    assertNull(places[uuid(1)]?.wish)
  }

  @Test
  fun `行きたい切替_場所が無ければ何もしない`() = runTest {
    assertNull(useCase.toggleWishlist(uuid(1)))
    assertNull(places[uuid(1)])
  }

  // ---- 履歴から行きたいに戻す（→ adr/0082） ----

  private suspend fun saveUndo(round: WishFulfillment, priority: Priority): PlaceEditUseCase.SaveResult {
    places.put(testPlace(uuid(1), name = "元の名前", fulfillments = listOf(round)))
    return useCase.saveEdits(item(), "元の名前", "", wishlist = true, priority = priority, visited = false, undoFulfillmentId = round.rowId)
  }

  @Test
  fun `行きたいに戻すを保存_記録なしで行った最後の回を消しその回の優先度と入れた日時で行きたいに戻す`() = runTest {
    val result = saveUndo(WishFulfillment(uuid(20), Priority.HIGH, wishedAt, null, WishFulfillmentSource.UNRECORDED, null), Priority.HIGH)

    assertFalse(result.undoRefused)
    val saved = places[uuid(1)]!!
    assertTrue(saved.fulfillments.isEmpty())
    assertEquals(Priority.HIGH, saved.wish?.priority)
    assertEquals(wishedAt, saved.wish?.wishedAt)
  }

  @Test
  fun `行きたいに戻すを保存_優先度を直していれば戻した行きたいに入れる`() = runTest {
    saveUndo(WishFulfillment(uuid(20), Priority.HIGH, wishedAt, null, WishFulfillmentSource.UNRECORDED, null), Priority.LOW)

    assertEquals(Priority.LOW, places[uuid(1)]?.wish?.priority)
  }

  @Test
  fun `行きたいに戻すを保存_戻せない回なら戻さず知らせ_新しく行きたいにも入れない`() = runTest {
    val round = WishFulfillment(uuid(20), Priority.HIGH, wishedAt, now, WishFulfillmentSource.STOP, StopId(uuid(10)))

    val result = saveUndo(round, Priority.HIGH)

    assertTrue(result.undoRefused)
    assertNull(places[uuid(1)]?.wish)
    assertEquals(listOf(round), places[uuid(1)]?.fulfillments)
  }

  @Test
  fun `行きたいに戻すを保存_入れた後の立ち寄りがもうあれば_その立ち寄りで改めて行ったになる`() = runTest {
    val arrival = wishedAt.plusSeconds(86_400)
    stops.stops[PlaceId(uuid(1))] = PlaceStops(listOf(StopFact(StopId(uuid(10)), arrival)))

    val result = saveUndo(WishFulfillment(uuid(20), Priority.HIGH, wishedAt, null, WishFulfillmentSource.UNRECORDED, null), Priority.HIGH)

    assertTrue(result.fulfilledAgain)
    val saved = places[uuid(1)]!!
    assertNull(saved.wish)
    val round = saved.fulfillments.single()
    assertEquals(WishFulfillmentSource.STOP, round.source)
    assertEquals(StopId(uuid(10)), round.stopId)
    assertEquals(arrival, round.fulfilledAt)
  }

  // ---- 別のまま残す（→ adr/0037） ----

  @Test
  fun `確認待ちの場所を別のまま残すと_場所の集約に残す印が付く`() = runTest {
    places.put(testPlace(uuid(1), name = "裏の入口", resolution = FacilityResolution(now, sameFacilityGooglePlaceId = "gp-same")))

    useCase.keepAsSeparatePlace(uuid(1))

    assertEquals(FacilityResolution(now, sameFacilityGooglePlaceId = "gp-same", keptSeparate = true), places[uuid(1)]?.resolution)
  }

  @Test
  fun `施設を選んだ直後に別のまま残すと_解決の記録が無い場所にも残す印が付く`() = runTest {
    places.put(testPlace(uuid(1), name = "裏の入口"))

    useCase.keepAsSeparatePlace(uuid(1))

    assertEquals(FacilityResolution(now, keptSeparate = true), places[uuid(1)]?.resolution)
  }

  @Test
  fun `場所を読んで保存するまでのほかの書き込みを待ってから残すので_残す印が消えない`() = runTest {
    places.put(testPlace(uuid(1), name = "裏の入口", resolution = FacilityResolution(now, sameFacilityGooglePlaceId = "gp-same")))
    val loaded = CompletableDeferred<Unit>()
    val gate = CompletableDeferred<Unit>()
    // 名前の解決のように、場所を読んでから丸ごと保存するまでの間に止まる書き込み（読んだ姿には残す印が無い）。
    val other = async {
      unitOfWork.run {
        val place = load(places, PlaceId(uuid(1)))!!
        loaded.complete(Unit)
        gate.await()
        place.rename(PlaceName.of("裏の入口（東）"), now)
        save(places, place)
      }
    }
    loaded.await()

    val keep = async { useCase.keepAsSeparatePlace(uuid(1)) }
    testScheduler.runCurrent()
    assertFalse("ほかの書き込みの間は書かない", places[uuid(1)]!!.resolution!!.keptSeparate)

    gate.complete(Unit)
    other.await()
    keep.await()

    assertEquals("裏の入口（東）", places[uuid(1)]?.name?.value)
    assertTrue("後から書くので、丸ごとの保存で消えない", places[uuid(1)]!!.resolution!!.keptSeparate)
  }
}
