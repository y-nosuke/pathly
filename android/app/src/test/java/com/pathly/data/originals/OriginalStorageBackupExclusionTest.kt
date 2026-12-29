package com.pathly.data.originals

import com.pathly.data.settings.PrefsOriginalStorageSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 鍵が端末の自動バックアップと引き継ぎに入らないこと（→ docs/specs/security.md の「写真の原本の保存先の鍵」）。 */
class OriginalStorageBackupExclusionTest {

  private val exclude = """<exclude domain="sharedpref" path="${PrefsOriginalStorageSettings.PREFS_NAME}.xml" />"""

  private fun count(name: String) = File("src/main/res/xml/$name").readText().split(exclude).size - 1

  @Test
  fun `自動バックアップと引き継ぎのすべてから外す`() {
    assertEquals(1, count("backup_rules.xml"))
    // クラウドのバックアップと、端末の引き継ぎの 2 か所。
    assertEquals(2, count("data_extraction_rules.xml"))
  }
}
