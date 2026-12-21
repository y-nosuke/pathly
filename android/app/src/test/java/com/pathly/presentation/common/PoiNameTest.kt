package com.pathly.presentation.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** 地図の施設をタップしたときの名前（→ docs/specs/map.md の「基本の考え方」）。 */
class PoiNameTest {

  @Test
  fun aWrappedMapLabel_becomesOneLine() {
    assertEquals(
      "ROAR COFFEEHOUSE & ROASTERY ROARCOFFEE Tokyo Hatchobori",
      poiLabelToName("ROAR COFFEEHOUSE\n& ROASTERY\nROARCOFFEE\nTokyo Hatchobori"),
    )
  }

  @Test
  fun blankLinesAndSurroundingSpaces_areDropped() {
    assertEquals("Artizon Museum アーティゾン美術館", poiLabelToName(" Artizon Museum \r\n\nアーティゾン美術館\n"))
  }

  @Test
  fun aOneLineLabel_staysAsIs() {
    assertEquals("喫茶ひなた", poiLabelToName("喫茶ひなた"))
  }
}
