package com.pathly.presentation.tracking

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.TrackView
import com.pathly.testing.n
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/** 記録画面の下のシートの「履歴」のタブ（この範囲の経路の一覧。選ぶ・上限・範囲の外の経路・探し直す）。 */
@RunWith(AndroidJUnit4::class)
class TrackOverlaySheetTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private fun track(id: Uuid, name: String) = TrackView(
    id = id,
    startTime = Date(1_700_000_000_000L + id.n * 86_400_000L),
    endTime = Date(1_700_000_000_000L + id.n * 86_400_000L + 3_600_000L),
    isActive = false,
    name = name,
    storedDistanceMeters = 1234.0,
    createdAt = Date(),
    updatedAt = Date(),
  )

  private fun show(initial: TrackOverlayState, onToggle: (TrackView) -> Unit = {}, onResearch: () -> Unit = {}) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          TrackOverlayTabContent(
            state = initial,
            onToggle = onToggle,
            onFocus = {},
            onClearAll = {},
            onResearch = onResearch,
          )
        }
      }
    }
  }

  @Test
  fun listsTracksInRange_andTogglesOnTap() {
    val a = track(uuid(1), "海沿いの散歩")
    var toggled: TrackView? = null
    show(TrackOverlayState(hasSearched = true, inRange = listOf(a)), onToggle = { toggled = it })

    composeTestRule.onNodeWithText("この範囲の経路 1件").assertIsDisplayed()
    composeTestRule.onNodeWithText("海沿いの散歩").assertIsDisplayed().performClick()
    assertEquals(a, toggled)
  }

  @Test
  fun emptyRange_showsMessage() {
    show(TrackOverlayState(hasSearched = true))

    composeTestRule.onNodeWithText("この範囲を通った経路はありません").assertIsDisplayed()
  }

  @Test
  fun atLimit_unselectedRowsAreDisabled_butSelectedCanBeRemoved() {
    val tracks = (1L..9L).map { track(uuid(it), "経路$it") }
    val selected = tracks.take(TRACK_OVERLAY_MAX).mapIndexed { i, t -> OverlayTrack(t, i) }
    show(TrackOverlayState(hasSearched = true, inRange = tracks, selected = selected))

    composeTestRule.onNodeWithText("地図に重ねる経路を選ぶ（8 / 8 本）").assertIsDisplayed()
    composeTestRule.onNodeWithTag("trackOverlayRow-${uuid(1)}").assertIsEnabled()
    composeTestRule.onNodeWithTag("trackOverlayList").performScrollToNode(hasTestTag("trackOverlayRow-${uuid(9)}"))
    composeTestRule.onNodeWithTag("trackOverlayRow-${uuid(9)}").assertIsNotEnabled()
  }

  @Test
  fun selectedOutsideRange_isListedSeparately() {
    val inside = track(uuid(1), "範囲の中の経路")
    val outside = track(uuid(2), "前に重ねた経路")
    show(
      TrackOverlayState(
        hasSearched = true,
        inRange = listOf(inside),
        selected = listOf(OverlayTrack(outside, 0)),
      ),
    )

    composeTestRule.onNodeWithText("範囲の外（重ねている経路）").assertIsDisplayed()
    composeTestRule.onNodeWithText("前に重ねた経路").assertIsDisplayed()
    composeTestRule.onNodeWithText("すべて外す").assertIsDisplayed()
  }

  @Test
  fun research_searchesAgain() {
    var researched = 0
    show(TrackOverlayState(), onResearch = { researched++ })

    composeTestRule.onNodeWithText("探し直す").performClick()
    assertEquals(1, researched)
  }

  @Test
  fun notSearchedYet_saysItWillSearch() {
    show(TrackOverlayState())

    composeTestRule.onNodeWithText("この範囲の経路").assertIsDisplayed()
    composeTestRule.onNodeWithText("地図の準備ができたら", substring = true).assertIsDisplayed()
  }
}
