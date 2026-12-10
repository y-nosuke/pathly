package com.pathly.data.repository

import com.pathly.domain.shared.WriteLock
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [WriteLock] を、場所と立ち寄りの窓口が共有している [PlaceStopSession.mutex] で行う。
 * 今の窓口の書き込みと、Unit of Work を通る新しい書き込みが同じロックで直列化される（→ adr/0067）。
 * 記録中の状態を記録の集約に移すとき（#368）に、ロックをここへ移す。
 */
@Singleton
class SessionWriteLock @Inject constructor(private val session: PlaceStopSession) : WriteLock {
  override suspend fun <T> withLock(block: suspend () -> T): T = session.mutex.withLock { block() }
}
