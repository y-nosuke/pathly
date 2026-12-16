package com.pathly.domain.usecase

import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.Priority
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.UnrecordedVisit
import com.pathly.domain.model.WishFulfillmentSource
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityResolution
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.FakePlaceStopsQueries
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.StopFact
import com.pathly.domain.place.Wish
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.TransactionRunner
import com.pathly.domain.repository.WishlistRepository
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.WriteLock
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

  private val wishlistRepository = mockk<WishlistRepository>(relaxed = true)
  private val placeRepository = mockk<PlaceRepository>(relaxed = true)

  /** 登録で作る場所には 100 から id を振る。 */
  private val places = FakePlaceRepository(firstId = 100L)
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
    wishlistRepository,
    placeRepository,
    unitOfWork,
    places,
    testPlaceAllocation(places, clock),
    stops,
    mockk<MergePlacesUseCase>(relaxed = true),
    mockk<DeletePlaceUseCase>(relaxed = true),
    clock,
  )

  @Before
  fun setup() {
    coEvery { wishlistRepository.isFacilityNamed(any()) } returns false
    coEvery { wishlistRepository.fetchPlaceDetails(any()) } returns null
    coEvery { wishlistRepository.placeHoldingFacility(any(), any()) } returns null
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
      googlePlaceId = "gp-1",
      isShownOnMap = { false },
    )

    assertTrue(result is PlaceEditUseCase.RegisterResult.Registered)
    // 施設の同一性で寄せる（施設が無ければ作る）。
    assertEquals(PlaceEditUseCase.RegisterResult.Registered(100L, alreadyExisted = false), result)
    assertEquals("gp-1", places[100L]?.facility?.googlePlaceId)
    assertEquals("カフェ", places[100L]?.name?.value)
    // POI は確認不要なので近くの既存は探さない。
    coVerify(exactly = 0) { wishlistRepository.findNearbyPlaces(any(), any()) }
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
      googlePlaceId = "gp-1",
      isShownOnMap = { false },
      knownDetails = known,
    )

    // 検索時に取得済みなので、登録でもう一度 Google を引かせない（オフラインでも施設情報が欠けない）。
    coVerify(exactly = 0) { wishlistRepository.fetchPlaceDetails(any()) }
    assertEquals(
      FacilityLink("gp-1", "カフェ", "東京都…", PlaceCategory("cafe", "カフェ"), Coordinate(35.0, 139.0)),
      places[100L]?.facility,
    )
    // Google が付けた名前を、自分で付けた名前には書かない。
    assertNull(places[100L]?.name)
  }

  @Test
  fun `別の施設の取得済み情報は使わず引き直す`() = runTest {
    val other = PlaceSearchResult("gp-other", "別の店", null, null, 35.0, 139.0)

    useCase.register(35.65, 139.9, null, false, Priority.MEDIUM, false, null, "gp-42", forceNewPlace = false, knownDetails = other)

    // 別施設の情報を取り違えて焼き込まない。
    coVerify { wishlistRepository.fetchPlaceDetails("gp-42") }
  }

  @Test
  fun `施設情報が取れなくてもタップ時の施設名は残す`() = runTest {
    useCase.register(35.0, 139.0, null, false, Priority.MEDIUM, false, null, "gp-9", forceNewPlace = false, googleName = "スタバ")

    // 住所・カテゴリは欠けても、タップ時に分かっている名前は残す（未命名にしない）。
    assertEquals(FacilityLink("gp-9", "スタバ"), places[100L]?.facility)
    assertNull(places[100L]?.name)
  }

  @Test
  fun `施設名がもう分かっている施設は引かない`() = runTest {
    coEvery { wishlistRepository.isFacilityNamed("gp-1") } returns true

    useCase.register(35.0, 139.0, null, false, Priority.MEDIUM, false, null, "gp-1", forceNewPlace = false)

    coVerify(exactly = 0) { wishlistRepository.fetchPlaceDetails(any()) }
  }

  @Test
  fun `登録は名前の付いた場所の名前を上書きしない`() = runTest {
    places.put(testPlace(100L, name = "前からの名前"))

    useCase.register(35.0, 139.0, "新しい名前", false, Priority.MEDIUM, false, null, null, forceNewPlace = false)

    assertEquals("前からの名前", places[100L]?.name?.value)
  }

  @Test
  fun `近くの既存が地図に見えていれば近接確認せず新規で登録する`() = runTest {
    places.put(testPlace(5L, name = "隣の店"))
    val nearby = RegisteredPlace(placeId = 5L, name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { wishlistRepository.findNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      googlePlaceId = null,
      isShownOnMap = { true },
    )

    // 30m 以内の場所に寄せず、新しく作る。
    assertEquals(PlaceEditUseCase.RegisterResult.Registered(100L, alreadyExisted = false), result)
    assertEquals(PlaceId(5L), places[5L]?.id)
  }

  @Test
  fun `地図の絞り込みで隠れた既存が近くにあれば登録せず確認を返す`() = runTest {
    // 最寄りは見えている。2 番目に近いものが絞り込みで隠れている。
    val visible = RegisteredPlace(placeId = 5L, name = "見えている店", latitude = 35.0, longitude = 139.0, isWishlisted = true)
    val hidden = RegisteredPlace(placeId = 6L, name = "隠れた店", latitude = 35.0001, longitude = 139.0)
    coEvery { wishlistRepository.findNearbyPlaces(any(), any()) } returns listOf(visible, hidden)

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      googlePlaceId = null,
      isShownOnMap = { it.isWishlisted },
    )

    assertEquals(PlaceEditUseCase.RegisterResult.NearbyFound(hidden), result)
    assertTrue("作らない", places.all.none { it.id.value >= 100L })
  }

  @Test
  fun `近くに既存があれば登録せず確認を返す`() = runTest {
    val nearby = RegisteredPlace(placeId = 5L, name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery { wishlistRepository.findNearbyPlaces(any(), any()) } returns listOf(nearby)

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      googlePlaceId = null,
      isShownOnMap = { false },
    )

    assertEquals(PlaceEditUseCase.RegisterResult.NearbyFound(nearby), result)
    // ユーザーが選ぶまで登録しない。
    assertTrue("作らない", places.all.none { it.id.value >= 100L })
  }

  @Test
  fun `近くに既存が無ければそのまま新規で登録する`() = runTest {
    coEvery { wishlistRepository.findNearbyPlaces(any(), any()) } returns emptyList()

    val result = useCase.registerWithNearbyCheck(
      latitude = 35.0,
      longitude = 139.0,
      name = null,
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      memo = null,
      googlePlaceId = null,
      isShownOnMap = { false },
    )

    assertEquals(PlaceEditUseCase.RegisterResult.Registered(100L, alreadyExisted = false), result)
  }

  @Test
  fun `行きたいONのときだけ wishlist に入れる`() = runTest {
    useCase.register(35.0, 139.0, null, wishlist = false, Priority.HIGH, visited = false, null, null, forceNewPlace = true)
    assertNull(places[100L]?.wish)

    useCase.register(35.0, 139.0, null, wishlist = true, Priority.HIGH, visited = false, null, null, forceNewPlace = true)
    assertEquals(Priority.HIGH, places[101L]?.wish?.priority)
  }

  @Test
  fun `登録と同時に行きたいと訪問済みを付けられる`() = runTest {
    useCase.register(35.0, 139.0, null, wishlist = true, Priority.LOW, visited = true, "メモ", null, forceNewPlace = true)

    val place = places[100L]!!
    assertEquals(Priority.LOW, place.wish?.priority)
    assertEquals(now, place.visitedMarkedAt)
    assertEquals("メモ", place.note?.value)
  }

  // ---- 既存の場所への紐付け ----

  @Test
  fun `紐付けはメモが空なら書き込まない`() = runTest {
    places.put(testPlace(5L))

    useCase.linkToExisting(placeId = 5L, wishlist = false, priority = Priority.MEDIUM, visited = false, memo = "  ")

    assertNull(places[5L]?.note)
    assertNull(places[5L]?.wish)
  }

  @Test
  fun `紐付けでメモと行きたいを反映する`() = runTest {
    places.put(testPlace(5L))

    useCase.linkToExisting(placeId = 5L, wishlist = true, priority = Priority.LOW, visited = false, memo = "また来たい")

    assertEquals("また来たい", places[5L]?.note?.value)
    assertEquals(Priority.LOW, places[5L]?.wish?.priority)
  }

  // ---- 編集の差分適用 ----

  private val wishedAt = Instant.parse("2026-06-01T00:00:00Z")

  /** 編集部が見せていた場所 [item] と同じ姿の集約を置き、[item] を返す。 */
  private fun given(
    name: String? = "元の名前",
    note: String? = null,
    wishlistId: Long? = null,
    priority: Priority? = null,
    markedVisitedAt: Date? = null,
    visitCount: Int = 0,
  ): PlaceListItem {
    places.put(
      testPlace(
        id = 1L,
        name = name,
        wish = wishlistId?.let { Wish(it, priority ?: Priority.MEDIUM, wishedAt, wishedAt) },
        visitedMarkedAt = markedVisitedAt?.toInstant(),
      ),
    )
    if (visitCount > 0) {
      stops.stops[PlaceId(1L)] = PlaceStops((1..visitCount).map { StopFact(StopId(it.toLong()), Instant.parse("2026-01-01T00:00:00Z")) })
    }
    return item(name, note, wishlistId, priority, markedVisitedAt, visitCount)
  }

  private fun item(
    name: String? = "元の名前",
    note: String? = null,
    wishlistId: Long? = null,
    priority: Priority? = null,
    markedVisitedAt: Date? = null,
    visitCount: Int = 0,
  ) = PlaceListItem(
    place = Place(
      id = 1L,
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
    val self = PlaceWithDistance(RegisteredPlace(1L, "自分", 35.0, 139.0), 0.0)
    val other = PlaceWithDistance(RegisteredPlace(2L, "隣", 35.0005, 139.0), 55.0)
    coEvery { placeRepository.findPlacesAround(35.0, 139.0, 200.0) } returns listOf(self, other)

    val candidates = useCase.findMergeCandidates(item())

    assertEquals(listOf(2L), candidates.map { it.place.placeId })
  }

  @Test
  fun `編集_変更が無ければ何も変えない`() = runTest {
    given()
    val before = places[1L]!!

    useCase.saveEdits(item(), name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false)

    val after = places[1L]!!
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
    val place = places[1L]!!
    assertEquals("新しい名前", place.name?.value)
    assertEquals("メモ", place.note?.value)
    assertEquals(Priority.HIGH, place.wish?.priority)
  }

  @Test
  fun `編集_名前は前後の空白を落とし空なら未命名に戻す`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "   ", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false)

    assertNull(places[1L]?.name)
  }

  @Test
  fun `編集_行きたいと訪問済みは同時に付けられる`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = true, priority = Priority.HIGH, visited = true)

    assertEquals(Priority.HIGH, places[1L]?.wish?.priority)
    // 訪問済みは行きたいではなく場所に付く。
    assertEquals(now, places[1L]?.visitedMarkedAt)
  }

  @Test
  fun `編集_行きたいに入れなくても訪問済みにできる`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = true)

    assertEquals(now, places[1L]?.visitedMarkedAt)
    assertNull(places[1L]?.wish)
  }

  @Test
  fun `編集_記録なしで行ったは選んだ日のその日の始まりで行きたいを終える`() = runTest {
    // → docs/specs/places.md の「記録の無い訪問で終える」・adr/0064
    val day = LocalDate.of(2019, 5, 3)
    val item = given(wishlistId = 9L, priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true, unrecordedVisit = UnrecordedVisit(day))

    val place = places[1L]!!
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
    val item = given(wishlistId = 9L, priority = Priority.LOW)
    places.put(testPlace(1L, name = "元の名前"))

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true, unrecordedVisit = UnrecordedVisit(null))

    assertTrue(places[1L]!!.fulfillments.isEmpty())
    assertEquals(now, places[1L]?.visitedMarkedAt)
  }

  @Test
  fun `編集_記録なしで行ったの日付が分からなければ日付なしで終え直した優先度で残す`() = runTest {
    val item = given(wishlistId = 9L, priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.HIGH, visited = true, unrecordedVisit = UnrecordedVisit(null))

    val fulfillment = places[1L]!!.fulfillments.single()
    assertNull(fulfillment.fulfilledAt)
    assertEquals(Priority.HIGH, fulfillment.priority)
  }

  @Test
  fun `編集_いま行きたいでなければ記録なしで行ったは何もしない`() = runTest {
    val item = given()

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false, unrecordedVisit = UnrecordedVisit(null))

    assertTrue(places[1L]!!.fulfillments.isEmpty())
  }

  @Test
  fun `編集_行きたいを外しても訪問済みの印は消さない`() = runTest {
    val marked = Date.from(Instant.parse("2026-02-01T00:00:00Z"))
    val item = given(wishlistId = 9L, priority = Priority.LOW, markedVisitedAt = marked)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = true)

    assertNull(places[1L]?.wish)
    assertEquals(marked.toInstant(), places[1L]?.visitedMarkedAt)
  }

  @Test
  fun `編集_立ち寄り記録があるときは手動の訪問済みを触らない`() = runTest {
    val marked = Date.from(Instant.parse("2026-02-01T00:00:00Z"))
    val item = given(wishlistId = 9L, priority = Priority.MEDIUM, markedVisitedAt = marked, visitCount = 3)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = true, priority = Priority.MEDIUM, visited = false)

    assertEquals(marked.toInstant(), places[1L]?.visitedMarkedAt)
  }

  @Test
  fun `編集_優先度の変更分だけ反映する`() = runTest {
    val item = given(wishlistId = 9L, priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = true, priority = Priority.HIGH, visited = false)

    val wish = places[1L]?.wish!!
    assertEquals(Priority.HIGH, wish.priority)
    // 同じ回のまま（入れた日時・行の id は変えない）。
    assertEquals(9L, wish.rowId)
    assertEquals(wishedAt, wish.wishedAt)
  }

  @Test
  fun `編集_見せていた行きたいが立ち寄りで終わっていたら_優先度も外すも何もしない`() = runTest {
    // 編集部は行きたい 9 を見せていたが、その間に立ち寄りで終わり、ほかの画面で入れ直されて今は 10 の回。
    val item = given(wishlistId = 9L, priority = Priority.LOW)
    places.put(testPlace(1L, name = "元の名前", wish = Wish(10L, Priority.MEDIUM, now, now)))

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = false)

    // 新しい回を、古い画面の操作で外さない。
    assertEquals(10L, places[1L]?.wish?.rowId)
  }

  @Test
  fun `編集_行きたいを外しても場所自体は残す`() = runTest {
    val item = given(wishlistId = 9L, priority = Priority.LOW)

    useCase.saveEdits(item, name = "元の名前", note = "", wishlist = false, priority = Priority.LOW, visited = false)

    assertNull(places[1L]?.wish)
    assertEquals("元の名前", places[1L]?.name?.value)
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
    val place = places[1L]!!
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
    coEvery { wishlistRepository.placeHoldingFacility("gp-42", 1L) } returns SameFacilityPlace(99L, "清瀧神社")
    val link = PlaceSearchResult("gp-42", "清瀧神社", "千葉県浦安市…", null, 35.65, 139.9)

    val result = useCase.saveEdits(item, name = "新しい名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false, link = link)

    assertTrue(result.linkRefused)
    val place = places[1L]!!
    assertNull(place.facility)
    assertEquals("gp-42", place.resolution?.sameFacilityGooglePlaceId)
    assertFalse(place.resolution!!.keptSeparate)
    assertEquals("新しい名前", place.name?.value)
  }

  // ---- 名前・メモ・訪問済みを 1 つずつ直す ----

  @Test
  fun `名前を変える`() = runTest {
    places.put(testPlace(1L, name = "売店"))

    useCase.rename(1L, "  カフェ  ")

    assertEquals("カフェ", places[1L]?.name?.value)
    assertEquals(now, places[1L]?.updatedAt)
  }

  @Test
  fun `メモを空にするとメモなし`() = runTest {
    places.put(testPlace(1L))
    useCase.editNote(1L, "メモ")
    assertEquals("メモ", places[1L]?.note?.value)

    useCase.editNote(1L, "  ")

    assertNull(places[1L]?.note)
  }

  @Test
  fun `立ち寄りのある場所には手動の訪問済みを付けない`() = runTest {
    places.put(testPlace(1L))
    stops.stops[PlaceId(1L)] = PlaceStops(listOf(StopFact(StopId(1L), now)))

    useCase.setVisited(1L, true)

    assertNull(places[1L]?.visitedMarkedAt)
  }

  // ---- 行きたいのワンタップの付け外し ----

  @Test
  fun `行きたい切替_入っていなければ優先度「中」で入れる`() = runTest {
    places.put(testPlace(1L))

    val result = useCase.toggleWishlist(1L)

    assertEquals(true, result)
    assertEquals(Priority.MEDIUM, places[1L]?.wish?.priority)
    assertEquals(now, places[1L]?.wish?.wishedAt)
  }

  @Test
  fun `行きたい切替_入っていれば外し、訪問済みには触らない`() = runTest {
    val marked = Instant.parse("2026-02-01T00:00:00Z")
    places.put(testPlace(1L, wish = Wish(7L, Priority.HIGH, wishedAt, wishedAt), visitedMarkedAt = marked))

    val result = useCase.toggleWishlist(1L)

    assertEquals(false, result)
    assertNull(places[1L]?.wish)
    assertEquals(marked, places[1L]?.visitedMarkedAt)
  }

  @Test
  fun `行きたい切替_素早い2回押しは順に処理し、入れて外す`() = runTest {
    places.put(testPlace(1L))

    val first = async { useCase.toggleWishlist(1L) }
    val second = async { useCase.toggleWishlist(1L) }

    // 2 回目は 1 回目が書いた後の姿を読む（Unit of Work のロックで直列になる）。
    assertEquals(true, first.await())
    assertEquals(false, second.await())
    assertNull(places[1L]?.wish)
  }

  @Test
  fun `行きたい切替_場所が無ければ何もしない`() = runTest {
    assertNull(useCase.toggleWishlist(1L))
    assertNull(places[1L])
  }

  // ---- 別のまま残す（→ adr/0037） ----

  @Test
  fun `確認待ちの場所を別のまま残すと_場所の集約に残す印が付く`() = runTest {
    places.put(testPlace(1, name = "裏の入口", resolution = FacilityResolution(now, sameFacilityGooglePlaceId = "gp-same")))

    useCase.keepAsSeparatePlace(1L)

    assertEquals(FacilityResolution(now, sameFacilityGooglePlaceId = "gp-same", keptSeparate = true), places[1]?.resolution)
  }

  @Test
  fun `施設を選んだ直後に別のまま残すと_解決の記録が無い場所にも残す印が付く`() = runTest {
    places.put(testPlace(1, name = "裏の入口"))

    useCase.keepAsSeparatePlace(1L)

    assertEquals(FacilityResolution(now, keptSeparate = true), places[1]?.resolution)
  }

  @Test
  fun `場所を読んで保存するまでのほかの書き込みを待ってから残すので_残す印が消えない`() = runTest {
    places.put(testPlace(1, name = "裏の入口", resolution = FacilityResolution(now, sameFacilityGooglePlaceId = "gp-same")))
    val loaded = CompletableDeferred<Unit>()
    val gate = CompletableDeferred<Unit>()
    // 名前の解決のように、場所を読んでから丸ごと保存するまでの間に止まる書き込み（読んだ姿には残す印が無い）。
    val other = async {
      unitOfWork.run {
        val place = load(places, PlaceId(1))!!
        loaded.complete(Unit)
        gate.await()
        place.rename(PlaceName.of("裏の入口（東）"), now)
        save(places, place)
      }
    }
    loaded.await()

    val keep = async { useCase.keepAsSeparatePlace(1L) }
    testScheduler.runCurrent()
    assertFalse("ほかの書き込みの間は書かない", places[1]!!.resolution!!.keptSeparate)

    gate.complete(Unit)
    other.await()
    keep.await()

    assertEquals("裏の入口（東）", places[1]?.name?.value)
    assertTrue("後から書くので、丸ごとの保存で消えない", places[1]!!.resolution!!.keptSeparate)
  }
}
