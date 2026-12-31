package com.pathly.data.photos

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** → docs/specs/photos.md の「追加する」 */
class ExifInstantTest {
  private val tokyo = ZoneId.of("Asia/Tokyo")

  private fun read(offset: String?) = exifInstant("2026:12:31 10:00:00", null, offset, tokyo)

  @Test
  fun writtenOffset_isUsed() {
    assertEquals(Instant.parse("2026-12-31T02:00:00Z"), read("+08:00"))
  }

  @Test
  fun missingOrUnreadableOffset_usesDeviceZone() {
    listOf(null, "", "   :  ", "abc").forEach { offset ->
      assertEquals(Instant.parse("2026-12-31T01:00:00Z"), read(offset))
    }
  }
}
