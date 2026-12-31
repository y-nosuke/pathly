package com.pathly.data.originals

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** 原本の名前（→ docs/specs/photos.md の「送る」）。 */
class OriginalKeyTest {

  private fun key(head: String) = originalKey(Instant.parse("2026-12-31T15:30:12Z"), ZoneId.of("Asia/Tokyo"), "a1b2c3d4e5f6", head.toByteArray(Charsets.ISO_8859_1))

  @Test
  fun namedByLocalTimeAndHashHead() {
    assertEquals("2027/01/2027-01-01_003012_a1b2c3d4.jpg", key("\u00FF\u00D8\u00FF\u00E1"))
  }

  @Test
  fun unknownTime_isNamedByWholeHash() {
    val bytes = "\u00FF\u00D8\u00FF\u00E1".toByteArray(Charsets.ISO_8859_1)

    assertEquals("undated/a1b2c3d4e5f6.jpg", originalKey(null, ZoneId.of("Asia/Tokyo"), "a1b2c3d4e5f6", bytes))
  }

  @Test
  fun extensionFollowsContent() {
    assertEquals(
      listOf("png", "webp", "heic", "avif", "bin"),
      listOf("\u0089PNG", "RIFF0000WEBP", "0000ftypheic", "0000ftypavif", "x").map { key(it).substringAfterLast('.') },
    )
  }
}
