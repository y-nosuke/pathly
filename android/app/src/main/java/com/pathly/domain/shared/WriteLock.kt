package com.pathly.domain.shared

/**
 * 書き込みを直列化する 1 つのロック（→ adr/0067。実装は data の `SessionWriteLock`）。
 *
 * **再入できない**。持ったまま、もう一度取ろうとすると止まる（[UnitOfWork] の中から別のアプリケーションサービスを呼ばない）。
 */
interface WriteLock {
  /** ロックを取って [block] を行い、終わったら放す。 */
  suspend fun <T> withLock(block: suspend () -> T): T
}
