package com.pathly.presentation.common

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 地図の吹き出しを押したときの処理の順番（→ docs/specs/plans.md の「計画のマーカーを押す」）。
 *
 * 地図は内部のロックを持ったまま押下を知らせるので、その中で画面を移るとアプリが固まる（→ docs/designs/ui.md）。
 * 地図そのものはテストに出せないため、地図が呼ぶ関数を主スレッドから直に呼んで確かめる。
 */
@RunWith(AndroidJUnit4::class)
class MapInfoBubbleClickTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val screen = object : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
  }
  private var opened = 0
  private lateinit var click: () -> Unit

  /** 押すと画面を移る（この画面が前面でなくなる）吹き出し。 */
  private fun show() {
    composeTestRule.runOnUiThread { screen.lifecycle.currentState = Lifecycle.State.RESUMED }
    composeTestRule.setContent {
      CompositionLocalProvider(LocalLifecycleOwner provides screen) {
        click = rememberMapInfoBubbleClick {
          opened++
          screen.lifecycle.currentState = Lifecycle.State.STARTED
        }
      }
    }
    composeTestRule.waitForIdle()
  }

  /** 地図からの知らせを [times] 回続けて受け、知らせを抜ける時点で開いた数を返す。 */
  private fun notifyFromMap(times: Int): Int {
    var openedInside = -1
    composeTestRule.runOnUiThread {
      repeat(times) { click() }
      openedInside = opened
    }
    // 主スレッドの順番待ちが空になるまで待つ（後回しにした処理が済む）。
    composeTestRule.waitForIdle()
    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    return openedInside
  }

  @Test
  fun click_opensAfterLeavingTheMapCallback() {
    show()

    assertEquals("地図の知らせの中では開かない", 0, notifyFromMap(times = 1))
    assertEquals("知らせを抜けてから開く", 1, opened)
  }

  @Test
  fun clickedTwiceQuickly_opensOnce() {
    show()
    notifyFromMap(times = 2)

    assertEquals(1, opened)
  }

  @Test
  fun clickedAfterReturning_opensAgain() {
    show()
    notifyFromMap(times = 1)
    composeTestRule.runOnUiThread { screen.lifecycle.currentState = Lifecycle.State.RESUMED }
    notifyFromMap(times = 1)

    assertEquals("戻ってきたら、また開ける", 2, opened)
  }
}
