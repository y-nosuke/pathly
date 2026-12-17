package com.pathly.presentation.places

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 「行きたいで N 回行った」から開く回ごとの一覧（→ docs/specs/places.md の「行きたいで行った回を辿る」・adr/0065）。
 * 並び・行の中身・押すと経路へ移ることを、編集部だけで確かめる（並びを作る DB は StopAndPlaceChangeIntegrationTest）。
 */
@RunWith(AndroidJUnit4::class)
class PlaceWishHistoryTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private var openedTrack: Uuid? = null

  @Test
  fun `行きたいで行った回数を押すと回ごとの一覧が開き経路のある回を押すとその経路へ移る`() {
    setEditor(history())

    composeTestRule.onNodeWithTag("placeWishHistory").performClick()

    composeTestRule.onNodeWithText("行きたいで行った").assertIsDisplayed()
    composeTestRule.onAllNodesWithTag("wishHistoryRow").assertCountEquals(3)
    composeTestRule.onNodeWithText("日本橋さんぽ").assertIsDisplayed()
    composeTestRule.onNodeWithText("日付は分からない").assertIsDisplayed()

    composeTestRule.onNodeWithText("日本橋さんぽ").performClick()

    assertEquals(uuid(42), openedTrack)
    composeTestRule.onNodeWithText("行きたいで行った").assertDoesNotExist()
  }

  @Test
  fun `記録なしで行った回は押しても移らない`() {
    setEditor(history())

    composeTestRule.onNodeWithTag("placeWishHistory").performClick()

    composeTestRule.onAllNodesWithTag("wishHistoryRow")[1].assertHasNoClickAction()
    composeTestRule.onNodeWithText("閉じる").performClick()
    composeTestRule.onNodeWithText("行きたいで行った").assertDoesNotExist()
    assertNull(openedTrack)
  }

  @Test
  fun `名前の無い経路は開始の時刻で出す`() {
    val start = LocalDate.of(2026, 12, 6).atTime(9, 5).atZone(ZoneId.systemDefault()).toInstant()
    val fulfillment = WishHistoryEntry(uuid(1), WishFulfillmentSource.STOP, Date.from(start), uuid(7), null, Date.from(start))

    assertEquals("9:05〜の経路", wishHistoryLabel(fulfillment))
    assertEquals("記録なしで行った", wishHistoryLabel(fulfillment.copy(source = WishFulfillmentSource.UNRECORDED, trackId = null)))
  }

  private fun history() = listOf(
    WishHistoryEntry(uuid(3), WishFulfillmentSource.STOP, Date(2_000_000), uuid(42), "日本橋さんぽ", Date(1_000_000)),
    WishHistoryEntry(uuid(2), WishFulfillmentSource.UNRECORDED, Date(1_000_000), null, null, null),
    WishHistoryEntry(uuid(1), WishFulfillmentSource.UNRECORDED, null, null, null, null),
  )

  private fun setEditor(history: List<WishHistoryEntry>) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          PlaceEditorBody(
            item = item(history.size),
            visits = emptyList(),
            onSave = { _, onDone -> onDone(PlaceSaveOutcome.Saved) },
            onDelete = {},
            onOpenTrack = { openedTrack = it },
            onFetchNearbyPois = { _, _ -> emptyList() },
            onSearchPredictions = { emptyList() },
            onFetchPrediction = { null },
            mergeActions = PlaceEditUi.None.mergeActions(),
            wishHistory = history,
          )
        }
      }
    }
  }

  /** 行きたいで [count] 回行った、いま行きたいでない場所。 */
  private fun item(count: Int) = PlaceListItem(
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
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
    fulfilledWishCount = count,
    lastFulfilledAt = Date(2_000_000),
  )
}
