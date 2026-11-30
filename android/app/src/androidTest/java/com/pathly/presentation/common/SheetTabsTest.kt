package com.pathly.presentation.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** シートのタブ（数が付いても・選んでも隣のタブが動かない）。 */
@RunWith(AndroidJUnit4::class)
class SheetTabsTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private var count by mutableIntStateOf(0)
  private var selected by mutableStateOf(0)

  private fun show() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        SheetTabs(
          tabs = listOf(SheetTab("記録", testTag = "a"), SheetTab("履歴", count = count, testTag = "b"), SheetTab("計画", testTag = "c")),
          selectedIndex = selected,
          onSelect = { selected = it },
        )
      }
    }
  }

  private fun left(tag: String): Dp = composeTestRule.onNodeWithTag(tag).getBoundsInRoot().left

  @Test
  fun countAndSelection_doNotShiftTheNextTab() {
    show()
    val before = left("c")

    // 数が付いても、右のタブは動かない。名前は「履歴 2」で読める。
    count = 2
    composeTestRule.waitForIdle()
    assertEquals(before, left("c"))
    composeTestRule.onNodeWithText("履歴 2").assertExists()

    // 選んで太字になっても動かない。
    selected = 1
    composeTestRule.waitForIdle()
    assertEquals(before, left("c"))
    composeTestRule.onNodeWithTag("b").assertIsSelected()
  }

  @Test
  fun tabsAreEvenlySpaced() {
    show()
    // どのタブも数の場所を取るので、名前の字数が同じタブは同じ幅（3 つの間隔がそろう）。
    assertEquals(left("b") - left("a"), left("c") - left("b"))
  }
}
