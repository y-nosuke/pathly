package com.pathly.domain.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** → docs/specs/photos.md の「保存先の設定」 */
class OriginalStorageConfigTest {

  private fun normalize(input: String) = OriginalStorageConfig.normalizeEndpoint(input, "photos")

  @Test
  fun `https のエンドポイントは、前後の空白と末尾の区切りを除いて使う`() {
    assertEquals("https://account.r2.cloudflarestorage.com", normalize(" https://account.r2.cloudflarestorage.com/ "))
  }

  @Test
  fun `末尾に付いたバケット名は取り除く`() {
    assertEquals("https://account.r2.cloudflarestorage.com", normalize("https://account.r2.cloudflarestorage.com/photos"))
  }

  @Test
  fun `バケット名は、小文字の英数字とハイフンの 3〜63 文字`() {
    assertTrue(OriginalStorageConfig.isBucketName("pathly-photos"))
    listOf("ab", "photos/sub", "Photos", "-photos", "photos ", "a".repeat(64)).forEach {
      assertFalse(it, OriginalStorageConfig.isBucketName(it))
    }
  }

  @Test
  fun `https でないもの・別のパスが付くものは使えない`() {
    assertNull(normalize("http://account.r2.cloudflarestorage.com"))
    assertNull(normalize("account.r2.cloudflarestorage.com"))
    assertNull(normalize("https://account.r2.cloudflarestorage.com/other"))
    assertNull(normalize("https://user@account.r2.cloudflarestorage.com"))
    assertNull(normalize("https://acc ount"))
  }
}
