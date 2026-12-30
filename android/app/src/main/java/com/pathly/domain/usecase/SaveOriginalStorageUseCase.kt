package com.pathly.domain.usecase

import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.domain.settings.OriginalStorageSettings
import javax.inject.Inject

/** 保存先は、読み書きできることを確かめてから保存する（→ docs/specs/photos.md の「保存先の設定」）。 */
class SaveOriginalStorageUseCase @Inject constructor(
  private val storage: OriginalStorage,
  private val settings: OriginalStorageSettings,
  private val uploads: OriginalUploads,
) {
  suspend operator fun invoke(config: OriginalStorageConfig): Result {
    val check = storage.check(config)
    if (check != StorageCheckResult.OK) return Result.CheckFailed(check)
    if (!settings.save(config)) return Result.NotStored
    // 保存先を入れる前に足した写真の原本を送る。
    uploads.reschedule()
    return Result.Saved
  }

  sealed interface Result {
    data object Saved : Result
    data class CheckFailed(val reason: StorageCheckResult) : Result

    /** 確かめられたが、端末に保存できなかった。 */
    data object NotStored : Result
  }
}
