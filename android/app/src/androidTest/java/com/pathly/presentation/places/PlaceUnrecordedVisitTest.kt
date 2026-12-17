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
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.usecase.UnrecordedVisit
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
import java.util.Date

/**
 * 場所の編集の「記録なしで行った」（→ docs/specs/places.md の「記録の無い訪問で終える」・adr/0064）。
 * 溜めて保存で確定すること・取り消せること・出る条件を、編集部だけで確かめる（DB は StopAndPlaceChangeIntegrationTest）。
 */
@RunWith(AndroidJUnit4::class)
class PlaceUnrecordedVisitTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private class Saved(val wishlist: Boolean, val priority: Priority, val visited: Boolean, val visit: UnrecordedVisit?)

  private var saved: Saved? = null

  @Test
  fun `日付は分からないで決めると溜まり保存で行きたいを外して訪問済みで渡る`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitUndated").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()

    composeTestRule.onNodeWithText("記録なしで行った: 日付は分からない（保存で確定）").assertIsDisplayed()
    // 溜めている間は優先度と「記録なしで行った」はしまい、訪問済みは保存で付くので切り替えさせない。
    composeTestRule.onNodeWithTag("placeUnrecordedVisit").assertDoesNotExist()
    composeTestRule.onNodeWithText("訪問済み").assertIsNotEnabled()

    composeTestRule.onNodeWithTag("placeSave").assertIsEnabled().performClick()
    val result = saved!!
    assertFalse("行きたいは外れる", result.wishlist)
    assertTrue("訪問済みになる", result.visited)
    assertEquals(Priority.HIGH, result.priority)
    assertEquals(UnrecordedVisit(null), result.visit)
  }

  @Test
  fun `訪問済みを外してから記録なしで行ったを保存しても保存の後に訪問済みの変更は残らない`() {
    setEditor(wishedItem().copy(markedVisitedAt = Date(0)))

    // 先に訪問済みの印を外し（保存していない）、それから記録なしで行ったを溜める。
    composeTestRule.onNodeWithText("訪問済み").performClick()
    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertTrue("訪問済みで渡る", saved!!.visited)
    // 保存の後、外した訪問済みが「変更あり」として残らない（もう一度保存して印を消さない）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `行った日は既定で今日になり保存で渡る`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(UnrecordedVisit(LocalDate.now()), saved!!.visit)
  }

  @Test
  fun `取り消すと行きたいに戻り保存する変更が無くなる`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithText("取り消す").performClick()

    composeTestRule.onNodeWithTag("placeUnrecordedVisitPending").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeUnrecordedVisit").assertIsDisplayed()
    // 変更が無ければ保存の行はしまう（閉じるの無い編集部）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `行きたいを押して入れ直すと溜めたのをやめる`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithText("行きたい").performClick()

    composeTestRule.onNodeWithTag("placeUnrecordedVisitPending").assertDoesNotExist()
    // 変更が無ければ保存の行はしまう（閉じるの無い編集部）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `やめると何も溜めない`() {
    setEditor(wishedItem())

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithText("やめる").performClick()

    composeTestRule.onNodeWithTag("placeUnrecordedVisitPending").assertDoesNotExist()
    // 変更が無ければ保存の行はしまう（閉じるの無い編集部）。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `いま行きたいでない場所には出ない`() {
    setEditor(wishedItem().copy(wishlistId = null, priority = null))

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").assertDoesNotExist()
  }

  @Test
  fun `行きたいを入れたばかりで保存していないうちは出ない`() {
    setEditor(wishedItem().copy(wishlistId = null, priority = null))

    composeTestRule.onNodeWithText("行きたい").performClick()

    composeTestRule.onNodeWithTag("placeUnrecordedVisit").assertDoesNotExist()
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
              saved = Saved(edits.wishlist, edits.priority, edits.visited, edits.unrecordedVisit)
              current = if (edits.unrecordedVisit != null) {
                current.copy(wishlistId = null, priority = null, markedVisitedAt = Date(0), fulfilledWishCount = 1)
              } else {
                current.copy(wishlistId = if (edits.wishlist) uuid(10) else null, priority = if (edits.wishlist) edits.priority else null)
              }
              onDone(PlaceSaveOutcome.Saved)
            },
            onDelete = {},
            onOpenTrack = {},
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
    composeTestRule.onNodeWithTag("placeUnrecordedVisit").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitUndated").performClick()
    composeTestRule.onNodeWithTag("unrecordedVisitDecide").performClick()
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertEquals(UnrecordedVisit(null), saved!!.visit)
    // 行きたいが付いた姿に戻らず、保存する変更も残らない。
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeUnrecordedVisit").assertDoesNotExist()
  }

  private fun setEditor(item: PlaceListItem) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          PlaceEditorBody(
            item = item,
            visits = emptyList(),
            onSave = { edits, onDone ->
              saved = Saved(edits.wishlist, edits.priority, edits.visited, edits.unrecordedVisit)
              onDone(PlaceSaveOutcome.Saved)
            },
            onDelete = {},
            onOpenTrack = {},
            onFetchNearbyPois = { _, _ -> emptyList() },
            onSearchPredictions = { emptyList() },
            onFetchPrediction = { null },
            mergeActions = PlaceEditUi.None.mergeActions(),
          )
        }
      }
    }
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
