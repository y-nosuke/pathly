package com.pathly.domain.repository

/**
 * いくつかの書き込みを 1 つのトランザクションにまとめる（→ adr/0066）。
 *
 * 編集を溜めて［保存］で確定する画面の保存は、名前・メモ・行きたいなどを別々の書き込みで入れる。
 * 1 つずつ入れると、途中の姿が画面に流れ（Room の Flow がコミットごとに値を出す）、途中で失敗すると一部だけ保存される。
 * [run] の中の書き込みは、全部入るか、どれも入らないかになる。
 */
interface TransactionRunner {
  /** [block] を 1 つのトランザクションで行う。[block] が例外を投げたら、中の書き込みはすべて戻る。 */
  suspend fun <T> run(block: suspend () -> T): T
}
