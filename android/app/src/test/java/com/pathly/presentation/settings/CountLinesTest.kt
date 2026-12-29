package com.pathly.presentation.settings

import com.pathly.data.backup.BackupCounts
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 書き出しの件数の表示を確かめる。→ docs/specs/photos.md */
class CountLinesTest {

  private fun counts(photos: Int?) = BackupCounts(tracks = 1, points = 0, stops = 0, places = 0, wishlist = 0, visited = 0, photos = photos)

  @Test
  fun photos_areListedWithNoteThatImagesAreNotIncluded() {
    assertTrue(countLines(counts(2)).contains("・写真 2件（写真の画像は含まれません）"))
  }

  @Test
  fun noPhotos_noLine() {
    assertFalse(countLines(counts(0)).contains("写真"))
    assertFalse(countLines(counts(null)).contains("写真"))
  }
}
