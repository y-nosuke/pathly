package com.pathly.data.originals

import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageSettings
import com.pathly.domain.track.OriginalState
import com.pathly.util.Logger
import java.time.ZoneId
import javax.inject.Inject

/** 送るのを待っている原本を R2 に送り、送れたら端末の写しを消す（→ docs/specs/photos.md の「送る」）。 */
class OriginalUploader @Inject constructor(
  private val dao: TrackPhotoDao,
  private val files: PhotoFiles,
  private val settings: OriginalStorageSettings,
  private val storage: OriginalStorage,
) {
  private val logger = Logger("OriginalUploader")

  /** 送り残しがあって後でやり直すなら false。保存先が未設定なら、写しを残したまま true。 */
  suspend fun uploadPending(): Boolean {
    val config = settings.config.value ?: return true
    var done = true
    for (photo in dao.pendingOriginals()) {
      val file = files.originalFile(photo.id)
      // 写しが無い（書き出しを別の端末で読み込んだ など）ものは、送れない。
      if (!file.isFile) {
        dao.setOriginalState(photo.id, OriginalState.NONE.name)
        continue
      }
      val bytes = file.readBytes()
      // 同じ原本を二度置かないように、送り済みならその名前を使う。
      val key = dao.originalKeyOf(photo.contentHash)
        ?: originalKey(photo.takenAt.toInstant(), ZoneId.systemDefault(), photo.contentHash, bytes)
      val result = storage.upload(config, key, bytes)
      if (result == StorageCheckResult.OK) {
        dao.setOriginalSent(photo.id, key)
        file.delete()
      } else {
        logger.w("Failed to upload an original: $result")
        done = false
        // 通信や鍵の問題は次の写真でも同じなので、そこでやめる。
        if (result != StorageCheckResult.FAILED) break
      }
    }
    return done
  }
}
