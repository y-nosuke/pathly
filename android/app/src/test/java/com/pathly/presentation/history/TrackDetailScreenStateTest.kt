package com.pathly.presentation.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

/** 拡大表示で送れる写真の範囲。→ docs/specs/photos.md の「地図での見え方」 */
class TrackDetailScreenStateTest {
  private val state = TrackDetailScreenState()
  private val first = Uuid.random()
  private val second = Uuid.random()

  @Test
  fun `地図の印から開くと、その印の写真だけを送れる`() {
    state.openPinPhotos(listOf(first, second))

    assertEquals(first, state.viewingPhotoId)
    assertEquals(setOf(first, second), state.viewingScope)
  }

  @Test
  fun `閉じると範囲を忘れ、一覧から開けば全部を送れる`() {
    state.openPinPhotos(listOf(first))
    state.viewingPhotoId = null
    state.viewingPhotoId = second

    assertNull(state.viewingScope)
  }
}
