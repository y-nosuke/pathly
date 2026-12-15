package com.pathly.data.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pathly.data.outbox.OutboxProcessor
import com.pathly.util.Logger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlin.coroutines.cancellation.CancellationException

/**
 * アウトボックス（後で処理するイベント → adr/0074）を処理するワーカー。ネットワークがつながっているときに動き、
 * 残った仕事（オフラインだった・通信に失敗した）があれば、指数の間隔を空けて再試行する。
 *
 * 処理の中身は [OutboxProcessor]（ワーカーは予約と結果の受け渡しだけ）。
 */
@HiltWorker
class OutboxWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  private val processor: OutboxProcessor,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result = try {
    if (processor.processAll()) Result.success() else Result.retry()
  } catch (e: CancellationException) {
    // WorkManager による取り消し。下で「失敗」と取り違えて再試行を積まないよう、素通しする。
    throw e
  } catch (e: Exception) {
    logger.w("Outbox processing failed; will retry", e)
    Result.retry()
  }

  companion object {
    internal const val UNIQUE_NAME = "outbox"

    /** #369 より前の、名前・地域を拾い直すワーカーの予約の名前（入れ替えた端末に残った予約を消す）。 */
    private val LEGACY_UNIQUE_NAMES = listOf("place_name_catch_up", "place_region_catch_up")

    private val logger = Logger("OutboxWorker")

    /**
     * 処理を予約する。すぐ動く予約（expedited）にし、枠が尽きていれば普通の予約にする（立ち寄り中の名前を早く出すため）。
     * ネットワークがつながったときに動く。もう予約してあれば積み増さない（動いている間に積まれた仕事も、同じ回で拾う）。
     */
    fun enqueue(context: Context) {
      val request = OneTimeWorkRequestBuilder<OutboxWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .build()
      WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /** 前の版の予約を消す（そのワーカーのクラスはもう無い）。 */
    fun cancelLegacyWork(context: Context) {
      val workManager = WorkManager.getInstance(context)
      LEGACY_UNIQUE_NAMES.forEach(workManager::cancelUniqueWork)
    }
  }
}
