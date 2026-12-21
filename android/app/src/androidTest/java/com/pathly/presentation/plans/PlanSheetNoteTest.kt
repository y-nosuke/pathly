package com.pathly.presentation.plans

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.newPlanDetail
import com.pathly.domain.query.withNote
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/** 計画のメモをシートの要約の下に出し、そこから書く（→ docs/specs/plans.md の「計画の詳細」）。 */
@RunWith(AndroidJUnit4::class)
class PlanSheetNoteTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private var noteClicks = 0
  private val saved = mutableListOf<String>()

  private val actions = PlanSheetActions(
    onPickPlaces = {},
    onSearchPlace = {},
    onPickOnMap = {},
    onAddMemo = {},
    onSummaryClick = {},
    onNoteClick = { noteClicks++ },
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

  @Test
  fun planWithNote_showsItUnderTheSummary_andPressingOpensTheNote() {
    setSheet(newPlanDetail("鎌倉散歩", Date(0)).withNote("紅葉が見頃。小町通りで昼ごはん"))

    composeTestRule.onNodeWithTag("planNote").assertIsDisplayed().assertTextEquals("紅葉が見頃。小町通りで昼ごはん")
    composeTestRule.onNodeWithText("メモを書く").assertDoesNotExist()
    composeTestRule.onNodeWithTag("planNote").performClick()
    assertEquals(1, noteClicks)
  }

  @Test
  fun planWithoutNote_showsWriteANote_andPressingOpensTheNote() {
    setSheet(newPlanDetail("鎌倉散歩", Date(0)))

    composeTestRule.onNodeWithTag("planNote").assertIsDisplayed().assertTextEquals("メモを書く")
    composeTestRule.onNodeWithTag("planNote").performClick()
    assertEquals(1, noteClicks)
  }

  @Test
  fun noteDialog_opensWithTheNote_andSavesWhatWasTyped() {
    val plan = newPlanDetail("鎌倉散歩", Date(0)).withNote("紅葉").plan
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlanNoteDialog(plan = plan, onSave = { saved += it }, onDismiss = {})
      }
    }

    composeTestRule.onNodeWithTag("planNoteField").performTextClearance()
    composeTestRule.onNodeWithTag("planNoteField").performTextInput("紅葉と夕日")
    composeTestRule.onNodeWithText("決める").performClick()
    assertEquals(listOf("紅葉と夕日"), saved)
  }
}
