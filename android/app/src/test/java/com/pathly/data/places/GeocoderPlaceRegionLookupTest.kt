package com.pathly.data.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 住所から地域を取り出す決まり（→ docs/specs/places.md の「一覧と詳細」・adr/0029）。 */
class GeocoderPlaceRegionLookupTest {

  @Test
  fun `市区町村は locality を使い_無ければ subAdminArea`() {
    assertEquals("渋谷区", cityOf("渋谷区", null))
    assertEquals("横浜市", cityOf("横浜市", null))
    assertEquals("西多摩郡", cityOf(null, "西多摩郡"))
    assertEquals("西多摩郡", cityOf(" ", "西多摩郡"))
    assertNull(cityOf(null, null))
  }
}
