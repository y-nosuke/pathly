package com.pathly.data.repository

import com.pathly.domain.shared.WriteLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 書き込みを直列化する 1 つのロック（[WriteLock] → adr/0067）。Unit of Work が使う。再解析の候補（[StopRepositoryImpl]）も、
 * DB を同じ時点の姿で読むために取る（Places への問い合わせはロックの外）。再入できない。
 */
@Singleton
class SessionWriteLock @Inject constructor() : WriteLock {
  private val mutex = Mutex()

  override suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
