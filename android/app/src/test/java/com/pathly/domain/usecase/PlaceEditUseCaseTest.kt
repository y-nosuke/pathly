package com.pathly.domain.usecase

import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceRegistration
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.Priority
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.UnrecordedVisit
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.TransactionRunner
import com.pathly.domain.repository.WishlistRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/**
 * 場所の登録・紐付け・編集の手順を検証する。
 *
 * この手順はもともと記録画面・経路詳細・場所タブの3つの ViewModel に重複しており、
 * さらに近接確認の分岐は Composable 側にあったためテストが無かった。ここに集約したので、
 * このテストが3画面分の挙動をまとめて守る。
 */
class PlaceEditUseCaseTest {

  private val wishlistRepository = mockk<WishlistRepository>(relaxed = true)
  private val placeRepository = mockk<PlaceRepository>(relaxed = true)

  // トランザクションに入った回数を数えるだけ（中身はそのまま行う。全部入るか戻るかは実 DB のテストで見る）。
  private var transactionCount = 0
  private val transactions = object : TransactionRunner {
    override suspend fun <T> run(block: suspend () -> T): T {
      transactionCount++
      return block()
    }
  }
  private val useCase = PlaceEditUseCase(wishlistRepository, placeRepository, transactions)

  @Before
  fun setup() {
    coEvery { wishlistRepository.registerPlace(any(), any(), any(), any(), any(), any(), any(), any()) } returns
      PlaceRegistration(placeId = 100L, alreadyExisted = false)
    coEvery { wishlistRepository.addToWishlist(any(), any()) } returns 200L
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
    // 施設の同一性で同定するので forceNewPlace は false。
    coVerify { wishlistRepository.registerPlace(35.0, 139.0, "カフェ", null, "gp-1", false, null) }
    // POI は確認不要なので近くの既存は探さない。
    coVerify(exactly = 0) { wishlistRepository.findNearbyPlaces(any(), any()) }
  }

  @Test
  fun `検索結果は取得済みの施設情報をそのまま渡す`() = runTest {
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

    // 検索時に取得済みなので、登録でもう一度 Google を引かせない。
    coVerify { wishlistRepository.registerPlace(35.0, 139.0, null, null, "gp-1", false, known) }
  }

  @Test
  fun `近くの既存が地図に見えていれば近接確認せず新規で登録する`() = runTest {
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

    assertTrue(result is PlaceEditUseCase.RegisterResult.Registered)
    coVerify { wishlistRepository.registerPlace(35.0, 139.0, null, null, null, true, null) }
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
    coVerify(exactly = 0) { wishlistRepository.registerPlace(any(), any(), any(), any(), any(), any(), any(), any()) }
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
    coVerify(exactly = 0) { wishlistRepository.registerPlace(any(), any(), any(), any(), any(), any(), any(), any()) }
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

    assertTrue(result is PlaceEditUseCase.RegisterResult.Registered)
    coVerify { wishlistRepository.registerPlace(35.0, 139.0, null, null, null, true, null) }
  }

  @Test
  fun `行きたいONのときだけ wishlist に入れる`() = runTest {
    useCase.register(35.0, 139.0, null, wishlist = false, Priority.HIGH, visited = false, null, null, forceNewPlace = true)
    coVerify(exactly = 0) { wishlistRepository.addToWishlist(any(), any()) }

    useCase.register(35.0, 139.0, null, wishlist = true, Priority.HIGH, visited = false, null, null, forceNewPlace = true)
    coVerify { wishlistRepository.addToWishlist(100L, Priority.HIGH) }
  }

  // ---- 既存の場所への紐付け ----

  @Test
  fun `紐付けはメモが空なら書き込まない`() = runTest {
    useCase.linkToExisting(placeId = 5L, wishlist = false, priority = Priority.MEDIUM, visited = false, memo = "  ")

    coVerify(exactly = 0) { wishlistRepository.updatePlaceNote(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.addToWishlist(any(), any()) }
  }

  @Test
  fun `紐付けでメモと行きたいを反映する`() = runTest {
    useCase.linkToExisting(placeId = 5L, wishlist = true, priority = Priority.LOW, visited = false, memo = "また来たい")

    coVerify { wishlistRepository.updatePlaceNote(5L, "また来たい") }
    coVerify { wishlistRepository.addToWishlist(5L, Priority.LOW) }
  }

  // ---- 編集の差分適用 ----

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
  fun `編集_変更が無ければ何も書き込まない`() = runTest {
    useCase.saveEdits(item(), name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = false)

    coVerify(exactly = 0) { wishlistRepository.renamePlace(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.updatePlaceNote(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.addToWishlist(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.removeFromWishlist(any()) }
  }

  @Test
  fun `編集_保存は1つのトランザクションで書く`() = runTest {
    useCase.saveEdits(item(), name = "新しい名前", note = "メモ", wishlist = true, priority = Priority.HIGH, visited = true)

    assertEquals(1, transactionCount)
    coVerify { wishlistRepository.renamePlace(1L, "新しい名前") }
    coVerify { wishlistRepository.addToWishlist(1L, Priority.HIGH) }
  }

  @Test
  fun `編集_行きたいと訪問済みは同時に付けられる`() = runTest {
    useCase.saveEdits(item(), name = "元の名前", note = "", wishlist = true, priority = Priority.HIGH, visited = true)

    coVerify { wishlistRepository.addToWishlist(1L, Priority.HIGH) }
    // 訪問済みは wishlist ではなく place に付く（行きたいの id を待つ必要が無い）。
    coVerify { wishlistRepository.setVisited(1L, true) }
  }

  @Test
  fun `編集_行きたいに入れなくても訪問済みにできる`() = runTest {
    useCase.saveEdits(item(), name = "元の名前", note = "", wishlist = false, priority = Priority.MEDIUM, visited = true)

    coVerify { wishlistRepository.setVisited(1L, true) }
    coVerify(exactly = 0) { wishlistRepository.addToWishlist(any(), any()) }
  }

  @Test
  fun `編集_記録なしで行ったは選んだ日のその日の始まりで行きたいを終える`() = runTest {
    // → docs/specs/places.md の「記録の無い訪問で終える」・adr/0064
    val day = LocalDate.of(2019, 5, 3)
    coEvery { wishlistRepository.fulfillWishWithoutStop(any(), any(), any()) } returns true

    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.LOW),
      name = "元の名前",
      note = "",
      wishlist = false,
      priority = Priority.LOW,
      visited = true,
      unrecordedVisit = UnrecordedVisit(day),
    )

    val expected = Date.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant())
    coVerify { wishlistRepository.fulfillWishWithoutStop(9L, Priority.LOW, expected) }
    coVerify(exactly = 0) { wishlistRepository.removeFromWishlist(any()) }
    coVerify(exactly = 0) { wishlistRepository.updateWishlist(any(), any()) }
    // 訪問済みの印は終えるときに一緒に付く（別に書かない）。
    coVerify(exactly = 0) { wishlistRepository.setVisited(any(), any()) }
  }

  @Test
  fun `編集_記録なしで行ったの前に立ち寄りで終わっていたら訪問済みはふつうに保存する`() = runTest {
    // 保存の前に、記録中の立ち寄りでその行きたいが終わっていた（記録なしで行ったは入らない）。
    coEvery { wishlistRepository.fulfillWishWithoutStop(any(), any(), any()) } returns false

    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.LOW),
      name = "元の名前",
      note = "",
      wishlist = false,
      priority = Priority.LOW,
      visited = true,
      unrecordedVisit = UnrecordedVisit(null),
    )

    coVerify { wishlistRepository.setVisited(1L, true) }
  }

  @Test
  fun `編集_記録なしで行ったの日付が分からなければ日付なしで終え直した優先度で残す`() = runTest {
    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.LOW),
      name = "元の名前",
      note = "",
      wishlist = false,
      priority = Priority.HIGH,
      visited = true,
      unrecordedVisit = UnrecordedVisit(null),
    )

    coVerify { wishlistRepository.fulfillWishWithoutStop(9L, Priority.HIGH, null) }
    coVerify(exactly = 0) { wishlistRepository.updateWishlist(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.removeFromWishlist(any()) }
  }

  @Test
  fun `編集_いま行きたいでなければ記録なしで行ったは何もしない`() = runTest {
    useCase.saveEdits(
      item(),
      name = "元の名前",
      note = "",
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      unrecordedVisit = UnrecordedVisit(null),
    )

    coVerify(exactly = 0) { wishlistRepository.fulfillWishWithoutStop(any(), any(), any()) }
  }

  @Test
  fun `編集_行きたいを外しても訪問済みの印は消さない`() = runTest {
    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.LOW, markedVisitedAt = Date()),
      name = "元の名前",
      note = "",
      wishlist = false,
      priority = Priority.LOW,
      visited = true,
    )

    coVerify { wishlistRepository.removeFromWishlist(9L) }
    coVerify(exactly = 0) { wishlistRepository.setVisited(any(), any()) }
  }

  @Test
  fun `編集_立ち寄り記録があるときは手動の訪問済みを触らない`() = runTest {
    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.MEDIUM, visitCount = 3),
      name = "元の名前",
      note = "",
      wishlist = true,
      priority = Priority.MEDIUM,
      visited = false,
    )

    coVerify(exactly = 0) { wishlistRepository.setVisited(any(), any()) }
  }

  @Test
  fun `編集_優先度の変更分だけ反映する`() = runTest {
    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.LOW),
      name = "元の名前",
      note = "",
      wishlist = true,
      priority = Priority.HIGH,
      visited = false,
    )

    coVerify { wishlistRepository.updateWishlist(9L, Priority.HIGH) }
  }

  @Test
  fun `編集_行きたいを外しても場所自体は残す`() = runTest {
    useCase.saveEdits(
      item(wishlistId = 9L, priority = Priority.LOW),
      name = "元の名前",
      note = "",
      wishlist = false,
      priority = Priority.LOW,
      visited = false,
    )

    coVerify { wishlistRepository.removeFromWishlist(9L) }
    coVerify(exactly = 0) { wishlistRepository.deletePlace(any()) }
  }

  @Test
  fun `編集_Google紐付けは名前やメモより先に適用する`() = runTest {
    val link = PlaceSearchResult(
      googlePlaceId = "gp-9",
      name = "スターバックス",
      address = "東京都",
      category = PlaceCategory("cafe", "カフェ"),
      latitude = 35.1,
      longitude = 139.1,
    )

    useCase.saveEdits(
      item(),
      name = "新しい名前",
      note = "",
      wishlist = false,
      priority = Priority.MEDIUM,
      visited = false,
      link = link,
    )

    coVerify { wishlistRepository.linkPlaceToGoogle(1L, link) }
    coVerify { wishlistRepository.renamePlace(1L, "新しい名前") }
  }

  // ---- 行きたいのワンタップの付け外し ----

  @Test
  fun `行きたい切替_入っていなければ優先度「中」で入れる`() = runTest {
    coEvery { wishlistRepository.getPlace(1L) } returns item(wishlistId = null)

    val result = useCase.toggleWishlist(1L)

    assertEquals(true, result)
    coVerify { wishlistRepository.addToWishlist(1L, Priority.MEDIUM) }
    coVerify(exactly = 0) { wishlistRepository.removeFromWishlist(any()) }
  }

  @Test
  fun `行きたい切替_入っていれば外し、訪問済みには触らない`() = runTest {
    coEvery { wishlistRepository.getPlace(1L) } returns
      item(wishlistId = 7L, priority = Priority.HIGH, markedVisitedAt = Date())

    val result = useCase.toggleWishlist(1L)

    assertEquals(false, result)
    coVerify { wishlistRepository.removeFromWishlist(7L) }
    coVerify(exactly = 0) { wishlistRepository.addToWishlist(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.setVisited(any(), any()) }
  }

  @Test
  fun `行きたい切替_素早い2回押しは順に処理し、入れて外す`() = runTest {
    // DB の代わりに今の状態を持つ。書き込みに時間がかかる間にもう 1 回押される状況を作る。
    var wishlistId: Long? = null
    coEvery { wishlistRepository.getPlace(1L) } coAnswers { item(wishlistId = wishlistId) }
    coEvery { wishlistRepository.addToWishlist(1L, any()) } coAnswers {
      delay(100)
      wishlistId = 7L
      7L
    }
    coEvery { wishlistRepository.removeFromWishlist(7L) } coAnswers { wishlistId = null }

    val first = async { useCase.toggleWishlist(1L) }
    val second = async { useCase.toggleWishlist(1L) }

    assertEquals(true, first.await())
    assertEquals(false, second.await())
    coVerify(exactly = 1) { wishlistRepository.addToWishlist(1L, Priority.MEDIUM) }
    coVerify(exactly = 1) { wishlistRepository.removeFromWishlist(7L) }
  }

  @Test
  fun `行きたい切替_場所が無ければ何もしない`() = runTest {
    coEvery { wishlistRepository.getPlace(1L) } returns null

    assertNull(useCase.toggleWishlist(1L))

    coVerify(exactly = 0) { wishlistRepository.addToWishlist(any(), any()) }
    coVerify(exactly = 0) { wishlistRepository.removeFromWishlist(any()) }
  }
}
