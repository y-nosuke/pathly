package com.pathly.data.outbox

import android.content.Context
import com.pathly.data.work.OutboxWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** アウトボックスの処理を予約する口（本番は WorkManager。テストは呼ばれた回数を数える）。 */
fun interface OutboxScheduler {
  fun schedule()
}

/** [OutboxWorker] に予約する。 */
@Singleton
class WorkManagerOutboxScheduler @Inject constructor(
  @param:ApplicationContext private val context: Context,
) : OutboxScheduler {
  override fun schedule() = OutboxWorker.enqueue(context)
}
