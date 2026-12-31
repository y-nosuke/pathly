package com.pathly.presentation.history.photos

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

/** ドラッグの指の位置から置き先を決める。→ docs/specs/photos.md の「撮影日時のない写真を移す」 */
class PhotoDragTest {

  private val list = Rect(0f, 100f, 300f, 500f)
  private val targets = listOf(Rect(10f, 120f, 290f, 200f), Rect(10f, 200f, 290f, 480f), Rect.Zero)

  @Test
  fun insideTheList_positionIsUnchanged() {
    assertEquals(Offset(50f, 110f), positionForDrop(Offset(50f, 110f), list, targets))
  }

  @Test
  fun beyondTheList_positionIsClampedToTheShownTargets() {
    assertEquals(Offset(50f, 120f), positionForDrop(Offset(50f, -40f), list, targets))
    assertEquals(Offset(50f, 479f), positionForDrop(Offset(50f, 900f), list, targets))
  }
}
