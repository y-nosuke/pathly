package com.pathly.presentation.plans

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.newPlanDetail
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/**
 * 計画の詳細の上のバーの見出しと ⋮（→ docs/designs/ui-direction.md の「⋮ に入れるもの」・docs/specs/plans.md）。
 * 名前は見出しのタップが入口なので ⋮ に重ねない。
 */
@RunWith(AndroidJUnit4::class)
class PlanDetailTopBarTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val plan = newPlanDetail("鎌倉散歩", Date(0))
  private lateinit var screen: PlanDetailScreenState

  private fun setBar() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        screen = rememberPlanDetailScreenState(initialRegisterDay = 1)
        PlanDetailTopBar(
          screen = screen,
          // 保存済み（新しい計画ではない）・下書きなし。
          edit = PlanEditState(PlanEditSnapshot(plan), saved = plan, persisted = PlanEditSnapshot(plan)),
          day = null,
          savedPlan = null,
          overdue = false,
          completionBanner = null,
          registeredPlaces = MapRegisteredPlaces(),
          linkedTrackCount = 0,
          showActualTracks = false,
          cancelUndoOverlap = { null },
          actions = PlanTopBarActions(
            onBack = {},
            onSelectDay = {},
            onToggleTracks = {},
            onSetStatus = {},
            onUndoStatus = {},
            onOpenHistory = {},
            onDelete = {},
          ),
          regionChips = {},
        )
      }
    }
  }

  @Test
  fun menu_hasNoTitle() {
    setBar()

    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithTag("planMenuDates").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planMenuDelete").assertIsDisplayed()
    composeTestRule.onNode(hasText("名前") and hasAnyAncestor(hasTestTag("mapOverflowMenu"))).assertDoesNotExist()
  }

  @Test
  fun titleClick_opensTitle() {
    setBar()

    // 見出し（押せると分かるよう鉛筆を添える）を押すと名前を開く。
    composeTestRule.onNodeWithTag("mapBackTitleEditIcon", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("鎌倉散歩").performClick()
    composeTestRule.runOnIdle { assertEquals(PlanDialog.Title, screen.dialog) }
  }
}
