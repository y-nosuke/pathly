package com.pathly.data.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pathly.data.originals.OriginalUploader
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.settings.AppSettings
import com.pathly.util.Logger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** 写真の原本を送るワーカー。中身は [OriginalUploader]。送り残しがあれば、間隔を空けて再試行する。 */
@HiltWorker
class OriginalUploadWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  private val uploader: OriginalUploader,
) : CoroutineWorker(appContext, params) {

  private val logger = Logger("OriginalUploadWorker")

  override suspend fun doWork(): Result = try {
    if (uploader.uploadPending()) Result.success() else Result.retry()
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logger.w("Uploading originals failed: ${e.javaClass.simpleName}")
    Result.retry()
  }
}

/** [OriginalUploads] の WorkManager による実装。既定は定額の通信（Wi-Fi）のときだけ動く。 */
@Singleton
class WorkManagerOriginalUploads @Inject constructor(
  @ApplicationContext private val context: Context,
  private val settings: AppSettings,
) : OriginalUploads {

  // 走っている回が一覧を読んだ後に増えた分を落とさないよう、後ろにつなぐ。
  override fun schedule() = enqueue(ExistingWorkPolicy.APPEND_OR_REPLACE)

  override fun ensureScheduled() = enqueue(ExistingWorkPolicy.KEEP)

  override fun reschedule() = enqueue(ExistingWorkPolicy.REPLACE)

  private fun enqueue(policy: ExistingWorkPolicy) {
    val network = if (settings.sendOriginalsOnMobile.value) NetworkType.CONNECTED else NetworkType.UNMETERED
    val request = OneTimeWorkRequestBuilder<OriginalUploadWorker>()
      .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
      .build()
    WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_NAME, policy, request)
  }

  private companion object {
    const val UNIQUE_NAME = "original_upload"
  }
}
