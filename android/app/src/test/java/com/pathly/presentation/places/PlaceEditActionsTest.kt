package com.pathly.presentation.places

import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/** 場所の編集の部品（場所タブ・記録画面・経路詳細で共有）。画面ごとの違いは引数で受ける。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaceEditActionsTest {

  private val useCase = mockk<PlaceEditUseCase>(relaxed = true)
  private val placeQueries = mockk<PlaceQueries>(relaxed = true)
  private val planQueries = mockk<PlanQueries>(relaxed = true)
  private val placeSearch = mockk<PlaceSearch>(relaxed = true)

  private val messages = mutableListOf<String>()
  private val errors = mutableListOf<String>()
  private val registered = mutableListOf<Uuid>()

  private val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)

  private fun TestScope.actions(
    shownOnMap: (Uuid?) -> (RegisteredPlace) -> Boolean = { { false } },
    placeNameOf: (Uuid) -> String? = { null },
  ) = PlaceEditActions(
    scope = this,
    placeEditUseCase = useCase,
    placeQueries = placeQueries,
    planQueries = planQueries,
    placeSearch = placeSearch,
    shownOnMap = shownOnMap,
    placeNameOf = placeNameOf,
    onMessage = { messages += it },
    onError = { errors += it },
    onRegistered = { registered += it },
  )

  private fun registerReturns(result: PlaceEditUseCase.RegisterResult) {
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns result
  }

  private fun PlaceEditActions.registerAtPoint(name: String? = "新しい場所", googleName: String? = null, mainPlaceId: Uuid? = null) = registerPlaceWithNearbyCheck(35.0, 139.0, name, true, Priority.HIGH, false, "メモ", googleName?.let { PickedFacility.OnMap("poi-1", it) }, mainPlaceId = mainPlaceId)

  // ---- 登録 ----

  @Test
  fun `登録_近くに既存があれば登録せず確認待ちにする`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    val actions = actions()

    actions.registerAtPoint()
    advanceUntilIdle()

    val prompt = actions.nearbyRegisterPrompt.value
    assertEquals(nearby, prompt?.nearby)
    assertEquals("新しい場所", prompt?.name)
    assertEquals("メモ", prompt?.memo)
    assertTrue("まだ何も知らせない", messages.isEmpty())
  }

  @Test
  fun `登録_見えているかの判断は押した時点の画面の条件を使う`() = runTest {
    val isShown = slot<(RegisteredPlace) -> Boolean>()
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), capture(isShown), any())
    } returns PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false)
    var askedMain: Uuid? = null
    val actions = actions(shownOnMap = { main ->
      askedMain = main;
      { it.placeId == main }
    })

    actions.registerAtPoint(mainPlaceId = uuid(5))
    advanceUntilIdle()

    assertEquals("場所詳細の主マーカーを画面に渡す", uuid(5), askedMain)
    assertTrue(isShown.captured(nearby))
  }

  @Test
  fun `登録_確認が要らなければ名前つきで知らせる`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    val actions = actions()

    actions.registerAtPoint(name = "カフェ")
    actions.registerAtPoint(name = " ")
    advanceUntilIdle()

    assertNull(actions.nearbyRegisterPrompt.value)
    assertEquals(listOf("「カフェ」を登録しました", "「場所」を登録しました"), messages)
  }

  @Test
  fun `登録_名前を付けていなければ施設名で知らせる`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    val actions = actions()

    actions.registerAtPoint(name = null, googleName = "神社")
    actions.registerAtPoint(name = " ", googleName = "神社")
    actions.registerAtPoint(name = "いつもの", googleName = "神社")
    actions.registerAtPoint(name = null, googleName = " ")
    advanceUntilIdle()

    assertEquals(
      listOf("「神社」を登録しました", "「神社」を登録しました", "「いつもの」を登録しました", "「場所」を登録しました"),
      messages,
    )
  }

  @Test
  fun `登録_既存の場所に相乗りしたら登録済みと知らせる`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = true))
    val actions = actions()

    actions.registerAtPoint()
    advanceUntilIdle()

    assertEquals(listOf("この場所は登録済みです"), messages)
  }

  @Test
  fun `登録_失敗の文言は3画面で同じ`() = runTest {
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } throws IllegalStateException("boom")
    val actions = actions()

    actions.registerAtPoint()
    advanceUntilIdle()

    assertEquals(listOf("場所を登録できませんでした"), errors)
  }

  @Test
  fun `近接確認_新規を選べば確認を閉じて必ず新しい場所を作る`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    coEvery {
      useCase.register(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false)
    val actions = actions()
    actions.registerAtPoint()
    advanceUntilIdle()

    actions.confirmNearbyNew()
    advanceUntilIdle()

    assertNull("確認は閉じる", actions.nearbyRegisterPrompt.value)
    coVerify { useCase.register(35.0, 139.0, "新しい場所", true, Priority.HIGH, false, "メモ", null, true) }
    assertEquals(listOf("「新しい場所」を登録しました"), messages)
  }

  @Test
  fun `近接確認_紐付けを選べば既存の場所へ反映する`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    val actions = actions()
    actions.registerAtPoint()
    advanceUntilIdle()

    actions.confirmNearbyLink()
    advanceUntilIdle()

    assertNull("確認は閉じる", actions.nearbyRegisterPrompt.value)
    coVerify { useCase.linkToExisting(uuid(5), true, Priority.HIGH, false, "メモ") }
    assertEquals(listOf("この場所に紐付けました"), messages)
  }

  @Test
  fun `近接確認_閉じれば何もしない`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    val actions = actions()
    actions.registerAtPoint()
    advanceUntilIdle()

    actions.dismissNearbyPrompt()
    actions.confirmNearbyLink()
    advanceUntilIdle()

    assertNull(actions.nearbyRegisterPrompt.value)
    coVerify(exactly = 0) { useCase.linkToExisting(any(), any(), any(), any(), any()) }
  }

  @Test
  fun `登録の結果の場所を返す_登録・紐付け・新規のどれでも`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = true))
    val actions = actions()
    actions.registerAtPoint()
    advanceUntilIdle()

    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    actions.registerAtPoint()
    advanceUntilIdle()
    actions.confirmNearbyLink()
    advanceUntilIdle()

    coEvery {
      useCase.register(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.Registered(uuid(11), alreadyExisted = false)
    actions.registerAtPoint()
    advanceUntilIdle()
    actions.confirmNearbyNew()
    advanceUntilIdle()

    assertEquals(listOf(uuid(9), uuid(5), uuid(11)), registered)
  }

  @Test
  fun `登録の結果の場所を返す_確認を閉じたら返さない`() = runTest {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    val actions = actions()
    actions.registerAtPoint()
    advanceUntilIdle()

    actions.dismissNearbyPrompt()
    advanceUntilIdle()

    assertTrue(registered.isEmpty())
  }

  // ---- 編集 ----

  @Test
  fun `保存_差分を適用して3画面とも保存しましたと知らせる`() = runTest {
    val item = item(uuid(1))

    var outcome: PlaceSaveOutcome? = null

    actions().savePlaceEdits(item, PlaceEdits("名前", "", false, Priority.MEDIUM, false)) { outcome = it }
    advanceUntilIdle()

    coVerify { useCase.saveEdits(item, "名前", "", false, Priority.MEDIUM, false, null, null) }
    assertEquals(listOf("保存しました"), messages)
    assertEquals(PlaceSaveOutcome.Saved, outcome)
  }

  @Test
  fun `保存_書けなかったら失敗を知らせて結果も失敗にする`() = runTest {
    coEvery { useCase.saveEdits(any(), any(), any(), any(), any(), any(), any(), any()) } throws IllegalStateException("書けなかった")
    var outcome: PlaceSaveOutcome? = null

    actions().savePlaceEdits(item(uuid(1)), PlaceEdits("名前", "", false, Priority.MEDIUM, false)) { outcome = it }
    advanceUntilIdle()

    assertTrue(messages.isEmpty())
    assertEquals(1, errors.size)
    assertEquals(PlaceSaveOutcome.Failed, outcome)
  }

  @Test
  fun `保存_施設の紐付けだけ断られたら結果で知らせる`() = runTest {
    coEvery { useCase.saveEdits(any(), any(), any(), any(), any(), any(), any(), any()) } returns PlaceEditUseCase.SaveResult(linkRefused = true)
    var outcome: PlaceSaveOutcome? = null

    actions().savePlaceEdits(item(uuid(1)), PlaceEdits("名前", "", false, Priority.MEDIUM, false)) { outcome = it }
    advanceUntilIdle()

    assertEquals(PlaceSaveOutcome.LinkRefused, outcome)
  }

  @Test
  fun `別の場所として残す`() = runTest {
    actions().keepAsSeparatePlace(uuid(3))
    advanceUntilIdle()

    coVerify { useCase.keepAsSeparatePlace(uuid(3)) }
    assertEquals(listOf("別の場所として残しました"), messages)
  }

  // ---- 削除・まとめる ----

  @Test
  fun `削除_名前つきで取り消しを待ち、出し終えたら消化する`() = runTest {
    coEvery { useCase.deletePlace(uuid(1)) } returns DeletePlaceUseCase.Result.Deleted(UndoToken(5))
    val actions = actions(placeNameOf = { if (it == uuid(1)) "カフェ" else null })

    actions.deletePlace(uuid(1))
    advanceUntilIdle()

    val undo = actions.deleteUndo.value
    assertEquals(1, undo.token)
    assertEquals("カフェ", undo.name)
    assertEquals(UndoToken(5), undo.undoToken)
    assertFalse(undo.isMerge)

    actions.consumeDeleteUndo()
    assertEquals("消化すると出すものが無い状態に戻る", 0, actions.deleteUndo.value.token)
  }

  @Test
  fun `削除_立ち寄りのある場所は消さずに伝える`() = runTest {
    coEvery { useCase.deletePlace(uuid(1)) } returns DeletePlaceUseCase.Result.HasStops
    val actions = actions()

    actions.deletePlace(uuid(1))
    advanceUntilIdle()

    assertEquals(0, actions.deleteUndo.value.token)
    assertEquals(listOf("立ち寄りのある場所は削除できません"), errors)
  }

  @Test
  fun `削除_失敗したら取り消しは出さない`() = runTest {
    coEvery { useCase.deletePlace(uuid(1)) } throws IllegalStateException("boom")
    val actions = actions()

    actions.deletePlace(uuid(1))
    advanceUntilIdle()

    assertEquals(0, actions.deleteUndo.value.token)
    assertEquals(listOf("削除できませんでした"), errors)
  }

  @Test
  fun `まとめる_まとめられたら削除と同じく取り消しを待つ`() = runTest {
    coEvery { useCase.mergeIntoSameFacility(uuid(1), uuid(2)) } returns UndoToken(7)
    val actions = actions()

    actions.mergeIntoSameFacility(item(uuid(1), name = "カフェ"), SameFacilityPlace(uuid(2), "本店"))
    advanceUntilIdle()

    val undo = actions.deleteUndo.value
    assertEquals(1, undo.token)
    assertEquals("カフェ", undo.name)
    assertEquals("本店", undo.mergedInto)
    assertEquals(UndoToken(7), undo.undoToken)
  }

  @Test
  fun `まとめる_まとめなかったら何も出さない`() = runTest {
    coEvery { useCase.mergeIntoSameFacility(any(), any()) } returns null
    val actions = actions()

    actions.mergeIntoSameFacility(uuid(1), "カフェ", SameFacilityPlace(uuid(2), "本店"))
    advanceUntilIdle()

    assertEquals(0, actions.deleteUndo.value.token)
  }

  @Test
  fun `取り消し_番号で戻し、戻せなければ伝える`() = runTest {
    coEvery { useCase.undo(UndoToken(5)) } returns true
    coEvery { useCase.undo(UndoToken(6)) } returns false
    val actions = actions()

    actions.undoDelete(UndoToken(5))
    advanceUntilIdle()
    assertTrue(errors.isEmpty())

    actions.undoDelete(UndoToken(6))
    advanceUntilIdle()
    assertEquals(listOf("元に戻せませんでした（その後に変更がありました）"), errors)
  }

  private fun item(id: Uuid, name: String? = null) = PlaceListItem(
    place = PlaceView(
      id = id,
      name = name,
      latitude = 35.0,
      longitude = 139.0,
      note = null,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
