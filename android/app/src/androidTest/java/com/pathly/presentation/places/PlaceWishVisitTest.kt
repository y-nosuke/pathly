package com.pathly.presentation.places

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.usecase.WishVisit
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の編集の「行った」（→ docs/specs/places.md の「行ったで終える」・adr/0064・adr/0082）。
 * 立ち寄りを選ぶか記録なしの日を選んで溜め、保存で確定すること・取り消せること・出る条件を、編集部だけで確かめる
 * （DB は StopAndPlaceChangeIntegrationTest）。
 */
@RunWith(AndroidJUnit4::class)
class PlaceWishVisitTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private class Saved(val wishlist: Boolean, val priority: Priority, val visited: Boolean, val visit: WishVisit?)

  private var saved: Saved? = null

  @Test
  fun `日付は分からないで決めると溜まり保存で行きたいを外して訪問済みで渡る`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitUndated").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()

    composeTestRule.onNodeWithText("記録なしで行った: 日付は分からない（保存で確定）").assertIsDisplayed()
    // 溜めている間は優先度と「記録なしで行った」はしまい、訪問済みは保存で付くので切り替えさせない。
    composeTestRule.onNodeWithTag("placeWishVisit").assertDoesNotExist()
    composeTestRule.onNodeWithText("訪問済み").assertIsNotEnabled()

    composeTestRule.onNodeWithTag("placeSave").assertIsEnabled().performClick()
    val result = saved!!
    assertFalse("行きたいは外れる", result.wishlist)
    assertTrue("訪問済みになる", result.visited)
    assertEquals(Priority.HIGH, result.priority)
    assertEquals(WishVisit.Unrecorded(null), result.visit)
  }

  @Test
  fun `訪問済みを外してから記録なしで行ったを保存しても保存の後に訪問済みの変更は残らない`() {
    setEditor(wishedItem().copy(markedVisitedAt = Date(0)))

    // 先に訪問済みの印を外し（保存していない）、それから記録なしで行ったを溜める。
    composeTestRule.onNodeWithText("訪問済み").performClick()
    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertTrue("訪問済みで渡る", saved!!.visited)
    // 保存の後、外した訪問済みが「変更あり」として残らない（もう一度保存して印を消さない）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `行った日は既定で今日になり保存で渡る`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(WishVisit.Unrecorded(LocalDate.now()), saved!!.visit)
  }

  @Test
  fun `取り消すと行きたいに戻り保存する変更が無くなる`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithText("取り消す").performClick()

    composeTestRule.onNodeWithTag("placeWishVisitPending").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeWishVisit").assertIsDisplayed()
    // 変更が無ければ保存の行はしまう（閉じるの無い編集部）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `行きたいを押して入れ直すと溜めたのをやめる`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithText("行きたい").performClick()

    composeTestRule.onNodeWithTag("placeWishVisitPending").assertDoesNotExist()
    // 変更が無ければ保存の行はしまう（閉じるの無い編集部）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `やめると何も溜めない`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithText("やめる").performClick()

    composeTestRule.onNodeWithTag("placeWishVisitPending").assertDoesNotExist()
    // 変更が無ければ保存の行はしまう（閉じるの無い編集部）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `いま行きたいでない場所には出ない`() {
    setEditor(wishedItem().copy(wishlistId = null, priority = null))

    composeTestRule.onNodeWithTag("placeWishVisit").assertDoesNotExist()
  }

  @Test
  fun `行きたいを入れたばかりで保存していないうちは出ない`() {
    setEditor(wishedItem().copy(wishlistId = null, priority = null))

    composeTestRule.onNodeWithText("行きたい").performClick()

    composeTestRule.onNodeWithTag("placeWishVisit").assertDoesNotExist()
    assertNull(saved)
  }

  @Test
  fun `同じ編集で行きたいを付けて保存してから記録なしで行ったを保存しても行きたいは戻らない`() {
    // 保存のたびに、購読している場所が DB の姿で流れ直すのをまねる。
    var current by mutableStateOf(wishedItem().copy(wishlistId = null, priority = null))
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          PlaceEditorBody(
            item = current,
            visits = emptyList(),
            onSave = { edits, onDone ->
              saved = Saved(edits.wishlist, edits.priority, edits.visited, edits.wishVisit)
              current = if (edits.wishVisit != null) {
                current.copy(wishlistId = null, priority = null, markedVisitedAt = Date(0), fulfilledWishCount = 1)
              } else {
                current.copy(wishlistId = if (edits.wishlist) uuid(10) else null, priority = if (edits.wishlist) edits.priority else null)
              }
              onDone(PlaceSaveOutcome.Saved)
            },
            onDelete = {},
            onOpenTrack = {},
            onOpenPlan = { _, _ -> },
            onFetchNearbyPois = { _, _ -> emptyList() },
            onSearchPredictions = { emptyList() },
            onFetchPrediction = { null },
            mergeActions = PlaceEditUi.None.mergeActions(),
          )
        }
      }
    }

    composeTestRule.onNodeWithText("行きたい").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()
    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitUndated").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(WishVisit.Unrecorded(null), saved!!.visit)
    // 行きたいが付いた姿に戻らず、保存する変更も残らない。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeWishVisit").assertDoesNotExist()
  }

  @Test
  fun `立ち寄りのある場所では立ち寄りが新しい順に並びいちばん新しいものを選んで保存できる`() {
    setEditor(wishedItem().copy(visitCount = 2), visits = listOf(visit(uuid(21), "浦安ドライブ", day = 29), visit(uuid(22), null, day = 3)))

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithText("記録した立ち寄りから").assertIsDisplayed()
    composeTestRule.onNodeWithText("浦安ドライブ", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("〜の経路", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()

    composeTestRule.onNodeWithTag("placeWishVisitPending").assertIsDisplayed()
    composeTestRule.onNodeWithText("行った: ", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(WishVisit.AtStop(uuid(21)), saved!!.visit)
    assertFalse(saved!!.wishlist)
  }

  @Test
  fun `古い立ち寄りを選ぶとその立ち寄りで渡る`() {
    setEditor(wishedItem().copy(visitCount = 2), visits = listOf(visit(uuid(21), "浦安ドライブ", day = 29), visit(uuid(22), null, day = 3)))

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("wishVisitStop_${uuid(22)}").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(WishVisit.AtStop(uuid(22)), saved!!.visit)
  }

  @Test
  fun `ほかの回がもう指している立ち寄りは出るが押せず初めの選択にもならない`() {
    setEditor(
      wishedItem().copy(visitCount = 2),
      visits = listOf(visit(uuid(21), "浦安ドライブ", day = 29), visit(uuid(22), null, day = 3)),
      wishHistory = listOf(WishHistoryEntry(uuid(30), WishFulfillmentSource.STOP, Date(0), uuid(41), "浦安ドライブ", Date(0), stopId = uuid(21), wishedAt = Date(0), priority = Priority.MEDIUM)),
    )

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("wishVisitStop_${uuid(21)}").assertIsNotEnabled()
    composeTestRule.onNodeWithText("行きたいで行った済").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(WishVisit.AtStop(uuid(22)), saved!!.visit)
  }

  @Test
  fun `立ち寄りから選んでから記録なしに切り替えられる`() {
    setEditor(wishedItem().copy(visitCount = 1), visits = listOf(visit(uuid(21), "浦安ドライブ", day = 29)))

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitUndated").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(WishVisit.Unrecorded(null), saved!!.visit)
  }

  @Test
  fun `立ち寄りの無い場所では立ち寄りの段を出さない`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeWishVisit").performClick()

    composeTestRule.onNodeWithText("記録した立ち寄りから").assertDoesNotExist()
    composeTestRule.onNodeWithTag("unrecordedVisitDated").assertIsDisplayed()
  }

  private fun setEditor(item: PlaceListItem, visits: List<PlaceVisit> = emptyList(), wishHistory: List<WishHistoryEntry> = emptyList()) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          PlaceEditorBody(
            item = item,
            visits = visits,
            wishHistory = wishHistory,
            onSave = { edits, onDone ->
              saved = Saved(edits.wishlist, edits.priority, edits.visited, edits.wishVisit)
              onDone(PlaceSaveOutcome.Saved)
            },
            onDelete = {},
            onOpenTrack = {},
            onOpenPlan = { _, _ -> },
            onFetchNearbyPois = { _, _ -> emptyList() },
            onSearchPredictions = { emptyList() },
            onFetchPrediction = { null },
            mergeActions = PlaceEditUi.None.mergeActions(),
          )
        }
      }
    }
  }

  /** 2026/11/[day] の立ち寄り（[name] の経路。null は名前なし）。 */
  private fun visit(stopId: Uuid, name: String?, day: Int): PlaceVisit {
    val at = Date.from(LocalDate.of(2026, 11, day).atTime(9, 5).atZone(ZoneId.systemDefault()).toInstant())
    return PlaceVisit(stopId = stopId, trackId = uuid(40 + day), outingDate = at, trackName = name, arrivalTime = at, departureTime = at)
  }

  /** いま行きたい（優先度は高）で、立ち寄りも訪問済みの印も無い場所。 */
  private fun wishedItem() = PlaceListItem(
    place = PlaceView(
      id = uuid(1),
      name = null,
      latitude = 35.32,
      longitude = 139.55,
      note = null,
      googleName = "喫茶ひなた",
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = uuid(10),
    priority = Priority.HIGH,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
