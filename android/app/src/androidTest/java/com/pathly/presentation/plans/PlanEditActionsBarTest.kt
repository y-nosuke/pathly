package com.pathly.presentation.plans

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.toContent
import com.pathly.testing.newPlanDetail
import com.pathly.testing.planEditState
import com.pathly.testing.uuid
import com.pathly.testing.withTitle
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/** 計画のシートの下端の「戻す」「進める」「下書き」「保存」の行（→ docs/specs/plans.md の「保存と下書き」）。 */
@RunWith(AndroidJUnit4::class)
class PlanEditActionsBarTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val base = newPlanDetail("鎌倉散歩", Date(0))
  private val changed = base.withTitle("鎌倉と江の島")
  private var edit by mutableStateOf(planEditState(base, saved = null, persisted = base))
  private val pressed = mutableListOf<String>()

  private fun setBar() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column {
          PlanEditActionsBar(
            edit = edit,
            onSaveDraft = { pressed += "draft" },
            onSave = { pressed += "save" },
            onUndo = { pressed += "undo" },
            onRedo = { pressed += "redo" },
          )
        }
      }
    }
  }

  @Test
  fun appearsOnlyAfterAChange() {
    setBar()
    composeTestRule.onNodeWithTag("planSave").assertDoesNotExist()

    edit = planEditState(changed, saved = null, persisted = base)
    composeTestRule.onNodeWithTag("planSave").assertIsDisplayed().assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("planSaveDraft").assertIsDisplayed().assertIsEnabled().performClick()
    assertEquals(listOf("save", "draft"), pressed)
  }

  @Test
  fun savedPlan_hasADraftButtonToo() {
    edit = planEditState(changed, saved = base, persisted = base)
    setBar()
    composeTestRule.onNodeWithTag("planSave").assertIsDisplayed().assertIsEnabled()
    composeTestRule.onNodeWithTag("planSaveDraft").assertIsDisplayed().assertIsEnabled()
  }

  @Test
  fun linkingATrack_showsSave() {
    edit = planEditState(base, saved = base, persisted = base, linkTrackIds = setOf(uuid(3)))
    setBar()
    composeTestRule.onNodeWithTag("planSave").assertIsDisplayed().assertIsEnabled()

    edit = planEditState(base, saved = base, persisted = base, unlinkTrackIds = setOf(uuid(3)))
    composeTestRule.onNodeWithTag("planSave").assertIsDisplayed().assertIsEnabled()
  }

  @Test
  fun whileSaving_saveSaysSaving_andNothingCanBePressed() {
    edit = planEditState(base, saved = base, persisted = base).edited(PlanEditSnapshot(changed.toContent())).copy(isSaving = true)
    setBar()
    composeTestRule.onNodeWithTag("planSave").assertIsNotEnabled().assertTextEquals("保存中…")
    composeTestRule.onNodeWithTag("planSaveDraft").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("planUndo").assertIsNotEnabled()
  }

  @Test
  fun newPlanOpenedFromItsDraft_canBeSaved_butNotDraftedAgain() {
    edit = planEditState(changed, saved = null, persisted = changed, draftId = uuid(1))
    setBar()
    composeTestRule.onNodeWithTag("planSave").assertIsEnabled()
    composeTestRule.onNodeWithTag("planSaveDraft").assertIsNotEnabled()
  }

  @Test
  fun undoAndRedo_areShownTogether_andOnlyTheAvailableOneCanBePressed() {
    val edited = planEditState(base, saved = base, persisted = base).edited(PlanEditSnapshot(changed.toContent()))
    edit = edited
    setBar()
    composeTestRule.onNodeWithTag("planUndo").assertIsDisplayed().assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("planRedo").assertIsDisplayed().assertIsNotEnabled()

    // 戻して保存済みと同じ中身になっても、進めるがあれば行は出たまま（保存は押せない）。
    edit = edited.undone()
    composeTestRule.onNodeWithTag("planUndo").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("planRedo").assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("planSave").assertIsNotEnabled()
    assertEquals(listOf("undo", "redo"), pressed)
  }
}
