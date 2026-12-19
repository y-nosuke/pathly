package com.pathly.presentation.plans

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.newPlanDetail
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/** 名前のダイアログ（→ docs/specs/plans.md の「計画の詳細」）。 */
@RunWith(AndroidJUnit4::class)
class PlanTitleDialogTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val saved = mutableListOf<String>()

  /** 欄に打たれている字（名札は入らない）がちょうど [text]。 */
  private fun hasEditableText(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text))

  private fun setDialog(title: String) {
    val plan = newPlanDetail(title, Date(0)).plan
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlanTitleDialog(plan = plan, onSave = { saved += it }, onDismiss = {})
      }
    }
  }

  @Test
  fun untitledPlan_opensWithAnEmptyField_andTypingReplacesTheDefault() {
    setDialog(NEW_PLAN_TITLE)
    // 欄は空で、「新しい計画」は名札に出る（打った字ではない）。
    composeTestRule.onNodeWithTag("planTitleField").assert(hasEditableText("")).assert(hasText(NEW_PLAN_TITLE))
    composeTestRule.onNodeWithText("空のときは「$NEW_PLAN_TITLE」のままです").assertExists()
    composeTestRule.onNodeWithTag("planTitleField").performTextInput("鎌倉散歩")
    composeTestRule.onNodeWithText("決める").performClick()

    assertEquals(listOf("鎌倉散歩"), saved)
  }

  @Test
  fun untitledPlan_canBeConfirmedEmpty() {
    setDialog(NEW_PLAN_TITLE)
    composeTestRule.onNodeWithText("決める").performClick()

    assertEquals(listOf(""), saved)
  }

  @Test
  fun namedPlan_opensWithItsName() {
    setDialog("鎌倉散歩")
    composeTestRule.onNodeWithTag("planTitleField").assert(hasEditableText("鎌倉散歩"))
    // 名前だけ（計画のメモはシートの要約の下から書く）。
    composeTestRule.onNodeWithText("メモ").assertDoesNotExist()
    composeTestRule.onNodeWithText("決める").performClick()

    assertEquals(listOf("鎌倉散歩"), saved)
  }
}
