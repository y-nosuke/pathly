package com.pathly.presentation.tracking

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopView
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/** 記録画面で地図の立ち寄りのピンを押したとき（→ docs/specs/map.md の「通常モード」）。 */
@RunWith(AndroidJUnit4::class)
class RecordingStopPinTapTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val stops = (1L..20L).map(::stop)

  private fun setContent(listShown: () -> Boolean = { true }): TrackingScreenState {
    lateinit var screen: TrackingScreenState
    composeTestRule.setContent {
      screen = rememberTrackingScreenState(trackPoints = emptyList(), isTracking = true)
      PathlyAndroidTheme {
        Column(Modifier.height(320.dp)) {
          if (listShown()) {
            RecordingStopList(
              stops = stops,
              currentStop = null,
              rowActions = RecordingStopRowActions(),
              selection = RecordingStopSelection(screen.highlightedStopId, screen.scrollToStopId, screen::onStopListScrolled),
            )
          }
        }
      }
    }
    return screen
  }

  @Test
  fun pinTap_scrollsToTheRowAndHighlightsIt_withoutOpeningThePicker() {
    val screen = setContent()

    // 新しい順なので、いちばん古い立ち寄りは見えていない。
    composeTestRule.onNodeWithText("場所1").assertDoesNotExist()
    composeTestRule.runOnIdle { screen.highlightStop(stops.first()) }

    composeTestRule.onNodeWithText("場所1").assertIsDisplayed().assertIsSelected()
    composeTestRule.runOnIdle {
      assertNull(screen.manualTarget)
      assertNull(screen.scrollToStopId)
    }
  }

  @Test
  fun pinTap_whileTheListIsHidden_showsTheRowWhenTheListComesBack() {
    var listShown by mutableStateOf(false)
    val screen = setContent { listShown }

    composeTestRule.runOnIdle {
      screen.highlightStop(stops.first())
      assertEquals(TrackingSheetTab.RECORD, screen.sheetTab)
    }
    composeTestRule.runOnIdle { listShown = true }

    composeTestRule.onNodeWithText("場所1").assertIsDisplayed().assertIsSelected()
  }

  @Test
  fun reassignFromTheBubble_isOfferedOnlyInNormalMode() {
    val screen = setContent()

    composeTestRule.runOnIdle {
      assertTrue(screen.canReassignFromMap)
      screen.manualMode = true
      assertFalse(screen.canReassignFromMap)
      screen.manualMode = false
      // 検索窓を開いたまま吹き出しを押しても、シートと重ならない。
      screen.openMapSearch()
      screen.reassign(stops.first())
      assertFalse(screen.mapSearchOpen)
      assertFalse(screen.canReassignFromMap)
    }
  }

  private fun stop(n: Long): StopView {
    val arrival = Date(1_700_000_000_000L + n * 3_600_000L)
    return StopView(
      id = uuid(n),
      place = PlaceView(
        id = uuid(n + 100),
        name = "場所$n",
        latitude = 35.0,
        longitude = 139.0,
        note = null,
        googleName = null,
        googleAddress = null,
        category = null,
        googlePlaceId = null,
        createdAt = Date(0L),
        updatedAt = Date(0L),
      ),
      trackId = uuid(1),
      arrivalTime = arrival,
      departureTime = Date(arrival.time + 1_800_000L),
    )
  }
}
