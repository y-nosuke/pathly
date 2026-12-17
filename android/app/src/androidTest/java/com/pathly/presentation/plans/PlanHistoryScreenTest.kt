package com.pathly.presentation.plans

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanStatusChange
import com.pathly.domain.query.PlanVersion
import com.pathly.domain.query.PlanVersionDiff
import com.pathly.domain.query.PlanView
import com.pathly.testing.n
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/** 変更の履歴の一覧と、版を見る画面のシート（→ docs/specs/plans.md の「変更の履歴」）。 */
@RunWith(AndroidJUnit4::class)
class PlanHistoryScreenTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private fun place(id: Uuid, day: Int, placeId: Uuid, name: String, time: Int? = null) = PlanItemView(id, uuid(1), day, id.n.toInt(), PlanPlace(placeId, name, 35.0, 139.0), null, null, time, null)

  private fun detail(vararg items: PlanItemView, days: Int = 2) = PlanDetail(PlanView(uuid(1), "鎌倉", null, null, days, Date(0), Date(0)), items.toList())

  private val first = detail(place(uuid(1), 1, uuid(10), "鶴岡八幡宮", time = 600), place(uuid(2), 1, uuid(20), "長谷寺"), place(uuid(3), 2, uuid(30), "江ノ島"))
  private val second = detail(place(uuid(1), 1, uuid(10), "鶴岡八幡宮", time = 570), place(uuid(2), 1, uuid(30), "江ノ島"), place(uuid(3), 1, uuid(40), "小町通り"))

  @Test
  fun versionRowsOpenTheVersion_statusRowsDoNot() {
    val opened = mutableListOf<Uuid>()
    val log = PlanHistoryLog(
      versions = listOf(PlanVersion(uuid(1), Date(1_000_000), null, first), PlanVersion(uuid(2), Date(3_000_000), null, second)),
      statusChanges = listOf(PlanStatusChange(uuid(5), Date(2_000_000), PlanStatus.TRAVELING, PlanStatusReason.LINKED, null)),
    )
    composeTestRule.setContent {
      PathlyAndroidTheme { PlanHistoryScreen(history = log, onBack = {}, onOpenVersion = { opened += it }) }
    }

    composeTestRule.onNodeWithText("今の版").assertIsDisplayed()
    composeTestRule.onNodeWithText("− 長谷寺（1日目）").assertIsDisplayed()
    composeTestRule.onNodeWithText("時刻 鶴岡八幡宮 10:00 → 9:30").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planHistoryRow:status:${uuid(5)}").assertIsDisplayed().assertHasNoClickAction()
    composeTestRule.onNodeWithTag("planHistoryRow:version:${uuid(1)}").assertHasClickAction().performClick()
    assertEquals(listOf(uuid(1)), opened)
  }

  @Test
  fun manyChangesStopAtTheLimit_andTheRestOpenInPlace() {
    val many = PlanDetail(PlanView(uuid(1), "鎌倉", null, null, 1, Date(0), Date(0)), (1L..7L).map { place(uuid(it), 1, uuid(it * 10), "場所$it") })
    val log = PlanHistoryLog(versions = listOf(PlanVersion(uuid(1), Date(1_000_000), null, detail(days = 1)), PlanVersion(uuid(2), Date(2_000_000), null, many)))
    composeTestRule.setContent {
      PathlyAndroidTheme { PlanHistoryScreen(history = log, onBack = {}, onOpenVersion = {}) }
    }

    composeTestRule.onNodeWithText("＋ 場所5").assertIsDisplayed()
    composeTestRule.onNodeWithText("＋ 場所6").assertDoesNotExist()
    composeTestRule.onNodeWithTag("planHistoryMore:version:${uuid(2)}").assertTextEquals("▾ ほか 2件").performClick()
    composeTestRule.onNodeWithText("＋ 場所7").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planHistoryMore:version:${uuid(2)}").assertTextEquals("▴ たたむ").performClick()
    composeTestRule.onNodeWithText("＋ 場所6").assertDoesNotExist()
  }

  @Test
  fun versionSheetShowsTheMarksAgainstThePreviousVersion() {
    val diff = PlanVersionDiff.of(first, second)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column {
          PlanVersionSheet(
            detail = second,
            previous = first,
            diff = diff,
            selectedDay = null,
            visitedPlaceIds = emptySet(),
            visitedSummary = null,
            showActuals = null,
            onToggleActuals = {},
            onDayClick = {},
            onItemClick = {},
          )
        }
      }
    }

    composeTestRule.onNodeWithText("9:30 着（前は 10:00 着）").assertIsDisplayed()
    composeTestRule.onNodeWithText("長谷寺").assertIsDisplayed()
    composeTestRule.onNodeWithText("この版で外した").assertIsDisplayed()
    composeTestRule.onNodeWithText("2日目から移した").assertIsDisplayed()
    composeTestRule.onNodeWithText("＋足した").assertIsDisplayed()
  }
}
