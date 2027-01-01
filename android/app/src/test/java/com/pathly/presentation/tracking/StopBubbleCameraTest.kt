package com.pathly.presentation.tracking

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 立ち寄りの吹き出しが検索窓・「記録中」のピルに隠れない位置（→ docs/specs/map.md の「通常モード」）。 */
class StopBubbleCameraTest {
  private val density = Density(1f)

  @Test
  fun enoughRoom_keepsTheDefaultCentering() {
    assertNull(stopBubbleAnchor(IntRect(0, 76, 411, 480), statusBar = 24, density = density))
  }

  @Test
  fun lowMap_movesThePinRightAndDown_clearOfTheSearchBarAndPill() {
    // 検索窓の下（24 + 64）に吹き出し（122）が収まり、右端から吹き出しの半分（128）空く。
    assertEquals(IntOffset(283, 210), stopBubbleAnchor(IntRect(0, 76, 411, 235), statusBar = 24, density = density))
  }

  @Test
  fun veryLowMap_keepsThePinAboveTheSheet() {
    assertEquals(IntOffset(283, 180), stopBubbleAnchor(IntRect(0, 76, 411, 180), statusBar = 24, density = density))
  }
}
