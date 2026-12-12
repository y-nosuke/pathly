package com.pathly.data.local.migration

import com.pathly.data.local.PathlyDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * [DatabaseMigrations.ALL_MIGRATIONS] が、最古の版から [PathlyDatabase.VERSION] まで途切れずにつながるか。
 * 破壊的フォールバックは無効なので、抜けがあると古い版の端末はアプリを開けなくなる。
 * 版ごとの中身は androidTest の MigrationTest が確かめる（→ docs/designs/testing.md の「DAO・マイグレーション（androidTest）」）。
 */
class MigrationChainTest {

  @Test
  fun `ALL_MIGRATIONS は最古の版から VERSION まで 1 つずつ途切れずにつながる`() {
    val migrations = DatabaseMigrations.ALL_MIGRATIONS.sortedBy { it.startVersion }
    var expectedStart = OLDEST_SUPPORTED_VERSION
    for (migration in migrations) {
      val name = "MIGRATION_${migration.startVersion}_${migration.endVersion}"
      if (migration.startVersion != expectedStart || migration.endVersion != expectedStart + 1) {
        fail(
          "ALL_MIGRATIONS が版 $expectedStart で途切れている（次にあるのは $name）。" +
            "MIGRATION_${expectedStart}_${expectedStart + 1} を DatabaseMigrations に書き、ALL_MIGRATIONS に足す。" +
            "版は 1 つずつ上げ、マイグレーションも 1 版ずつ書く（CLAUDE.md の「守ること」・docs/designs/testing.md）",
        )
      }
      expectedStart = migration.endVersion
    }
    assertEquals(
      "ALL_MIGRATIONS が版 $expectedStart までしか無い。PathlyDatabase.VERSION（${PathlyDatabase.VERSION}）まで " +
        "MIGRATION_${expectedStart}_${expectedStart + 1} 以降を書き、ALL_MIGRATIONS に足す（破壊的フォールバックは無効）",
      PathlyDatabase.VERSION,
      expectedStart,
    )
  }

  private companion object {
    /** 移行を受け持つ最古の版（MIGRATION_1_2 から）。 */
    const val OLDEST_SUPPORTED_VERSION = 1
  }
}
