package com.pathly.presentation.places

import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.PointOfInterest
import com.pathly.domain.query.RegisteredPlace
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「地図で選ぶ」で、選んだ対象の地点（青いピンを出す位置）を引く
 * （→ docs/specs/places.md の「登録済みの施設を選んだらその場所を開く」）。
 */
class PlaceSheetTargetTest {

  private val places = listOf(RegisteredPlace(uuid(1), "喫茶ひなた", 35.32, 139.55), RegisteredPlace(uuid(2), "海の公園", 35.34, 139.63))

  @Test
  fun `空き地点と施設は、押した位置`() {
    val latLng = LatLng(35.0, 139.0)

    assertEquals(latLng, PlaceSheetTarget.NewPoint(latLng).latLngIn(places))
    assertEquals(latLng, PlaceSheetTarget.NewPoi(PointOfInterest(latLng, "poi-1", "喫茶ひなた")).latLngIn(places))
  }

  @Test
  fun `登録済みの場所は、その場所の位置（計画やお出掛けから戻ってもピンが消えない）`() {
    assertEquals(LatLng(35.34, 139.63), PlaceSheetTarget.Existing(uuid(2)).latLngIn(places))
  }

  @Test
  fun `場所が見つからなければ、位置は無い`() {
    assertNull(PlaceSheetTarget.Existing(uuid(9)).latLngIn(places))
  }
}
