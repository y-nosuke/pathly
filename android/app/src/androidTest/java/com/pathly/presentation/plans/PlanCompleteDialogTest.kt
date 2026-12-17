package com.pathly.presentation.plans

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 「完了にしますか？」（→ docs/specs/plans.md の「完了にするか聞く」）。 */
@RunWith(AndroidJUnit4::class)
class PlanCompleteDialogTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val answers = mutableListOf<Pair<Boolean, Boolean>>()

  private fun setDialog() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlanCompleteDialog(
          prompt = PlanCompletePrompt(uuid(1), "鎌倉散歩", placeCount = 2, visitedCount = 1, unvisitedNames = listOf("報国寺")),
          onAnswer = { complete, stopAsking -> answers += complete to stopAsking },
        )
      }
    }
  }

  @Test
  fun completing_withoutTheCheck_keepsAsking() {
    setDialog()
    composeTestRule.onNodeWithText("「鎌倉散歩」を完了にしますか？").assertIsDisplayed()
    composeTestRule.onNodeWithText("・報国寺").assertIsDisplayed()

    composeTestRule.onNodeWithTag("planCompletePromptDone").performClick()

    assertEquals(listOf(true to false), answers)
  }

  @Test
  fun keepGoing_withTheCheck_stopsAsking() {
    setDialog()

    composeTestRule.onNodeWithTag("planCompletePromptStopAsking").performClick()
    composeTestRule.onNodeWithTag("planCompletePromptKeep").performClick()

    assertEquals(listOf(false to true), answers)
  }
}
