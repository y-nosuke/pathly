package com.pathly.data.repository

import com.pathly.domain.shared.WriteLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 書き込みを直列化する 1 つのロック（[WriteLock] → adr/0067）。Unit of Work と、まだ Unit of Work に移っていない今の窓口
 * （再解析 [StopRepositoryImpl]・名前の解決 [PlaceRepositoryImpl]）が同じロックを使う。再入できない。
 */
@Singleton
class SessionWriteLock @Inject constructor() : WriteLock {
  private val mutex = Mutex()

  override suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
