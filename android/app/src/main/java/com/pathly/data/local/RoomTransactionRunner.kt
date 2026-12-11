package com.pathly.data.local

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.pathly.domain.repository.TransactionRunner
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [TransactionRunner] を Room の `withTransaction` で行う（DAO の `@Transaction` の関数を中で呼んでもよい）。
 *
 * 確認を遅らせた外部キー（→ adr/0070）は、COMMIT の前にここで確かめ、このトランザクションで違反が増えていれば例外を投げて ROLLBACK させる
 * （前からある違反（古い書き出しの読み込みなど）で、以後の書き込みが全部止まらないよう、始めと比べる）。
 * COMMIT そのものが違反で失敗すると、SQLite はトランザクションを開いたまま残し、Android はそれを ROLLBACK せずに
 * 接続を返す（書いた変更が見えたまま残り、次の書き込みも同じトランザクションに入る）ため、COMMIT まで持ち越さない。
 */
@Singleton
class RoomTransactionRunner @Inject constructor(private val database: PathlyDatabase) : TransactionRunner {

  /** 確認を遅らせた外部キーを持つテーブル（スキーマは版の中で変わらないので、最初に 1 回だけ引く）。 */
  @Volatile
  private var deferredTables: List<String>? = null

  override suspend fun <T> run(block: suspend () -> T): T = database.withTransaction {
    val before = countViolations()
    val result = block()
    val after = countViolations()
    for ((table, count) in after) {
      if (count > (before[table] ?: 0)) throw SQLiteConstraintException("FOREIGN KEY constraint failed (deferred: $table)")
    }
    result
  }

  /** 確認を遅らせた外部キーを持つテーブルごとの、外部キーの違反の数。 */
  private fun countViolations(): Map<String, Int> = (deferredTables ?: findDeferredTables().also { deferredTables = it }).associateWith { table ->
    // テーブルを指定するので、そのテーブルの行だけを見る（点・立ち寄りのような大きいテーブルは見ない）。
    database.query("PRAGMA foreign_key_check(`$table`)", null).use { it.count }
  }

  private fun findDeferredTables(): List<String> = database.query(
    "SELECT name FROM sqlite_master WHERE type = 'table' AND sql LIKE '%DEFERRABLE INITIALLY DEFERRED%'",
    null,
  ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
}
