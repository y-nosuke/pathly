package com.pathly.data.backup

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import com.pathly.data.settings.PrefsOriginalStorageSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SharedPreferences のファイルが、どれも書き出し・読み込みの対象（[DataBackupManager.PREFS_NAMES]）に入っているか。
 * 漏れると、その設定は書き出されず、機種変更で消える（→ docs/specs/backup.md の「何が入るか」）。
 * 秘密を持つファイルは書き出しに入れないので、理由を添えて [NOT_EXPORTED] に挙げる。
 *
 * 見分け方: `getSharedPreferences` に渡すのは、そのクラスの `PREFS_NAME` という定数だけにする。
 * その決まりと、`PREFS_NAME` の値がすべて `PREFS_NAMES` にあることを確かめる。
 */
class PrefsNamesTest {

  private val scope = Konsist.scopeFromProduction()

  @Test
  fun `getSharedPreferences に渡すのは PREFS_NAME という名前の定数だけ`() {
    scope.files
      .filterNot { it.name in NAME_PASSING_FILES }
      .filter { SHARED_PREFS_CALL.containsMatchIn(it.text) }
      .assertFalse(
        additionalMessage = "SharedPreferences のファイル名は、そのクラスの companion object に const val PREFS_NAME = \"pathly_...\" と置き、" +
          "getSharedPreferences(PREFS_NAME, ...) で開く。そのうえで DataBackupManager.PREFS_NAMES に足す" +
          "（書き出しの対象にするため。CLAUDE.md の「守ること」・docs/specs/backup.md）。" +
          "getDefaultSharedPreferences は使わない",
      ) { file ->
        DEFAULT_PREFS_CALL.containsMatchIn(file.text) ||
          SHARED_PREFS_CALL.findAll(file.text).any { it.groupValues[1].trim() != "PREFS_NAME" }
      }
  }

  @Test
  fun `PREFS_NAME はすべて PREFS_NAMES に入っている`() {
    val declared = scope.properties()
      .filter { it.name == "PREFS_NAME" }
      .map { "${it.containingFile.name}.kt" to it.value?.removeSurrounding("\"") }
    assertTrue("PREFS_NAME の定数が見つからない（ソースが読めていない）", declared.isNotEmpty())

    val missing = declared.filter { (_, value) -> value !in DataBackupManager.PREFS_NAMES && value !in NOT_EXPORTED }
    assertEquals(
      "次の SharedPreferences が書き出しの対象に入っていない: $missing。" +
        "DataBackupManager.PREFS_NAMES に <クラス>.PREFS_NAME を足す（CLAUDE.md の「守ること」・docs/specs/backup.md）",
      emptyList<Pair<String, String?>>(),
      missing,
    )
  }

  private companion object {
    /**
     * 書き出しに入れないと仕様で決めたファイル。写真の原本の保存先の鍵（→ docs/specs/security.md の
     * 「写真の原本の保存先の鍵」。書き出しのファイルは暗号化しないため）。秘密でない設定はここに足さない。
     */
    val NOT_EXPORTED = setOf(PrefsOriginalStorageSettings.PREFS_NAME)

    /** 名前を引数で受けて開くファイル（PREFS_NAMES を回して書き出し・読み込みをする）。 */
    val NAME_PASSING_FILES = setOf("BackupArchive")

    val SHARED_PREFS_CALL = Regex("""\bgetSharedPreferences\(\s*([^,)]+)""")
    val DEFAULT_PREFS_CALL = Regex("""getDefaultSharedPreferences\(""")
  }
}
