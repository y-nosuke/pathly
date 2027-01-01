package com.pathly.presentation.common

import com.google.maps.android.compose.MarkerState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 吹き出しが出ているピンをもう一度押すと閉じる（→ docs/specs/map.md の「通常モード」）。 */
class MapInfoWindowStateTest {
  private var now = 1_000L
  private val infoWindow = MapInfoWindowState { now }
  private val first = MarkerState()
  private val second = MarkerState()

  @Test
  fun sameMarkerAgain_mapClosesItJustBeforeTheTap_staysClosed_thenOpensAgain() {
    infoWindow.onMarkerClick(first)

    // 地図は「閉じた → タップ」の順に続けて知らせる。
    infoWindow.onInfoWindowClose(first)
    now += 1
    assertTrue(infoWindow.closeOnReclick(first))
    assertFalse(infoWindow.isOpen)

    // 3 回目のタップは、すぐでも開く。
    assertFalse(infoWindow.closeOnReclick(first))
  }

  @Test
  fun sameMarkerAgain_stillOpen_closes() {
    infoWindow.onMarkerClick(first)

    assertTrue(infoWindow.closeOnReclick(first))
    assertFalse(infoWindow.isOpen)
  }

  @Test
  fun closedEarlierByTappingElsewhere_opensAgain() {
    infoWindow.onMarkerClick(first)
    infoWindow.onInfoWindowClose(first)
    now += 1_000

    assertFalse(infoWindow.closeOnReclick(first))
  }

  @Test
  fun anotherMarker_opensThatOne() {
    infoWindow.onMarkerClick(first)
    infoWindow.onInfoWindowClose(first)
    now += 1

    assertFalse(infoWindow.closeOnReclick(second))
  }
}
