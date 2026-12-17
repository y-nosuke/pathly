package com.pathly.presentation.plans

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.newPlanDetail
import com.pathly.domain.query.withDates
import com.pathly.domain.query.withMemoAdded
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/** 計画のシートの日の終わりの「＋ 足す」（→ docs/specs/plans.md の「場所を足す」）。 */
@RunWith(AndroidJUnit4::class)
class PlanSheetAddToDayTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val pressed = mutableListOf<String>()

  private val actions = PlanSheetActions(
    onPickPlaces = { pressed += "pick:$it" },
    onSearchPlace = { pressed += "search:$it" },
    onPickOnMap = { pressed += "map:$it" },
    onAddMemo = { pressed += "memo:$it" },
    onSummaryClick = {},
    onDayClick = {},
    onRemoveDay = {},
    onItemClick = {},
    onEdit = {},
    onMoveToDay = {},
    onOpenPlace = {},
    onRemove = {},
    onReorder = {},
  )

  private fun setSheet(detail: PlanDetail) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column {
          PlanSheetContent(detail = detail, listState = rememberLazyListState(), actions = actions)
        }
      }
    }
  }

  private fun pressAdd(day: Int, menu: String) {
    composeTestRule.onNodeWithTag("planSheetList").performScrollToNode(hasTestTag("planAddToDay$day"))
    composeTestRule.onNodeWithTag("planAddToDay$day").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithText(menu).performClick()
  }

  @Test
  fun eachDayHasItsOwnAdd_andTheMenuAddsToThatDay() {
    setSheet(newPlanDetail("鎌倉と江の島", Date(0)).withDates(null, 3).withMemoAdded(1, "昼食", null, null, id = uuid(1)))

    pressAdd(1, "登録済みの場所から選ぶ")
    pressAdd(2, "検索して足す")
    pressAdd(3, "地図で選ぶ")
    pressAdd(2, "予定を足す")
    assertEquals(listOf("pick:1", "search:2", "map:3", "memo:2"), pressed)
  }

  @Test
  fun emptyDay_showsOnlyTheAdd() {
    setSheet(newPlanDetail("鎌倉と江の島", Date(0)).withDates(null, 2))

    composeTestRule.onNodeWithText("まだ何もありません").assertDoesNotExist()
    composeTestRule.onNodeWithTag("planAddToDay1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planAddToDay2").assertIsDisplayed()
  }

  @Test
  fun dayTrip_hasOneAddAtTheEnd_andNoTopButtons() {
    setSheet(newPlanDetail("鎌倉散歩", Date(0)).withMemoAdded(1, "昼食", null, null, id = uuid(1)))

    composeTestRule.onNodeWithTag("planAddToDay1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planAddToDay2").assertDoesNotExist()
    composeTestRule.onNodeWithTag("planAddPlaces").assertDoesNotExist()
    pressAdd(1, "予定を足す")
    assertEquals(listOf("memo:1"), pressed)
  }
}
