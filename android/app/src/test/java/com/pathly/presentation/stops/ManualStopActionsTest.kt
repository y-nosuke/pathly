package com.pathly.presentation.stops

import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.usecase.AddManualStopUseCase
import com.pathly.domain.usecase.LiveStopUseCase
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.domain.usecase.StopPlaceCandidatesUseCase
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/** 立ち寄りを手で足す・付け直す部品（記録画面と経路詳細で共有）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ManualStopActionsTest {

  private val useCase = mockk<AddManualStopUseCase>(relaxed = true)
  private val stopEditUseCase = mockk<StopEditUseCase>(relaxed = true)
  private val liveStopUseCase = mockk<LiveStopUseCase>(relaxed = true)
  private val stopPlaceCandidates = mockk<StopPlaceCandidatesUseCase>(relaxed = true)

  private val messages = mutableListOf<String>()
  private val errors = mutableListOf<String>()

  private val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
  private val arrival = Date(1_000)
  private val departure = Date(2_000)

  private fun TestScope.actions(trackId: Uuid? = uuid(7)) = ManualStopActions(
    scope = this,
    addManualStopUseCase = useCase,
    stopEditUseCase = stopEditUseCase,
    liveStopUseCase = liveStopUseCase,
    stopPlaceCandidates = stopPlaceCandidates,
    trackId = { trackId },
    shownOnMap = { { false } },
    onMessage = { messages += it },
    onError = { errors += it },
  )

  private fun addReturns(result: AddManualStopUseCase.AddResult) {
    coEvery {
      useCase.addWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns result
  }

  private fun ManualStopActions.addAtPoint() = addManualStopWithNearbyCheck(35.0, 139.0, arrival, departure, "新しい場所", null, pointedOnMap = true)

  @Test
  fun `追加_足せたら知らせる`() = runTest {
    addReturns(AddManualStopUseCase.AddResult.Added(uuid(1)))
    val actions = actions()

    actions.addAtPoint()
    advanceUntilIdle()

    coVerify { useCase.addWithNearbyCheck(uuid(7), 35.0, 139.0, arrival, departure, "新しい場所", null, any(), null, true) }
    assertNull(actions.nearbyStopPrompt.value)
    assertEquals(listOf("立ち寄りを足しました"), messages)
  }

  @Test
  fun `追加_経路が無ければ何もしない`() = runTest {
    val actions = actions(trackId = null)

    actions.addAtPoint()
    actions.addManualStopForPlace(uuid(5), arrival, departure)
    advanceUntilIdle()

    coVerify(exactly = 0) { useCase.addWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    coVerify(exactly = 0) { useCase.addForExistingPlace(any(), any(), any(), any()) }
    assertTrue(messages.isEmpty())
  }

  @Test
  fun `追加_近くに既存があれば足さずに確認待ちにする`() = runTest {
    addReturns(AddManualStopUseCase.AddResult.NearbyFound(nearby))
    val actions = actions()

    actions.addAtPoint()
    advanceUntilIdle()

    val prompt = actions.nearbyStopPrompt.value
    assertEquals(nearby, prompt?.nearby)
    assertEquals(arrival, prompt?.arrivalTime)
    assertTrue("まだ何も知らせない", messages.isEmpty())
  }

  @Test
  fun `近接確認_紐付けを選べば既存の場所に足す`() = runTest {
    addReturns(AddManualStopUseCase.AddResult.NearbyFound(nearby))
    val actions = actions()
    actions.addAtPoint()
    advanceUntilIdle()

    actions.confirmNearbyStopLink()
    advanceUntilIdle()

    assertNull("確認は閉じる", actions.nearbyStopPrompt.value)
    coVerify { useCase.addForExistingPlace(uuid(7), uuid(5), arrival, departure) }
    assertEquals(listOf("立ち寄りを足しました"), messages)
  }

  @Test
  fun `近接確認_新規を選べば新しい場所で足す`() = runTest {
    addReturns(AddManualStopUseCase.AddResult.NearbyFound(nearby))
    val actions = actions()
    actions.addAtPoint()
    advanceUntilIdle()

    actions.confirmNearbyStopNew()
    advanceUntilIdle()

    assertNull("確認は閉じる", actions.nearbyStopPrompt.value)
    coVerify { useCase.addAsNew(uuid(7), 35.0, 139.0, arrival, departure, "新しい場所") }
    assertEquals(listOf("立ち寄りを足しました"), messages)
  }

  @Test
  fun `既存の場所に足すのに失敗したら知らせる`() = runTest {
    coEvery { useCase.addForExistingPlace(any(), any(), any(), any()) } throws IllegalStateException("boom")
    val actions = actions()

    actions.addManualStopForPlace(uuid(5), arrival, departure)
    advanceUntilIdle()

    assertTrue(messages.isEmpty())
    assertEquals(listOf("立ち寄りを足せませんでした"), errors)
  }

  @Test
  fun `付け直しに失敗したら知らせる`() = runTest {
    coEvery { stopEditUseCase.reassign(any(), any(), any()) } throws IllegalStateException("boom")

    actions().reassignStop(uuid(1), StopPlaceChoice.New("手入力"))
    advanceUntilIdle()

    coVerify { stopEditUseCase.reassign(uuid(7), uuid(1), StopPlaceChoice.New("手入力")) }
    assertEquals(listOf("場所を選び直せませんでした"), errors)
  }

  @Test
  fun `場所を選ぶ_近くの場所を読めなければ知らせて空にする`() = runTest {
    coEvery { stopPlaceCandidates.nearby(any()) } throws IllegalStateException("db")

    val places = actions().nearbyStopPlaces(Coordinate(35.0, 139.0))

    assertEquals(emptyList<Any>(), places)
    assertEquals(listOf("登録済みの場所を読めませんでした"), errors)
  }

  @Test
  fun `場所を選ぶ_空き地点の近くの隠れた場所は地図に見えていないものだけ`() = runTest {
    coEvery { stopPlaceCandidates.hiddenNear(any(), any()) } answers { secondArg<(RegisteredPlace) -> Boolean>().let { shown -> nearby.takeUnless(shown) } }

    // 地図に見えていない（shownOnMap が false）ので、近接確認の相手になる。
    assertEquals(nearby, actions().hiddenPlaceNear(Coordinate(35.0, 139.0)))
  }
}
