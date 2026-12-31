package com.pathly.data.originals

import com.pathly.data.local.dao.OriginalDao
import com.pathly.data.local.dao.OutboxDao
import com.pathly.data.local.entity.OriginalEntity
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.gateway.OriginalStorage
import com.pathly.domain.gateway.StorageCheckResult
import com.pathly.domain.settings.OriginalStorageConfig
import com.pathly.domain.settings.OriginalStorageSettings
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.ZoneId
import java.util.Date
import javax.inject.Inject

/**
 * アウトボックスの原本の仕事を処理する（→ docs/specs/photos.md の「送る」「消す」・docs/adr/0091）。
 * 何をするかは、仕事を積んだときではなく、処理するときの状態で決まる。
 *
 * | 原本の状態 | 使う写真がある | 使う写真が無い |
 * | --- | --- | --- |
 * | 送信待ち | `originals/` に送る | `trash/` に送る |
 * | 送信済み | 何もしない | `trash/` に移す |
 */
class OriginalSync @Inject constructor(
  private val outbox: OutboxDao,
  private val originals: OriginalDao,
  private val files: PhotoFiles,
  private val cache: OriginalCache,
  private val settings: OriginalStorageSettings,
  private val storage: OriginalStorage,
  private val clock: Clock,
) {
  private val logger = Logger("OriginalSync")

  /** 仕事を残して後でやり直すなら false。保存先が未設定なら、仕事と写しを残したまま true。 */
  suspend fun processAll(): Boolean {
    val config = settings.config.value ?: return true
    var done = true
    for (event in outbox.originalEvents()) {
      val hash = event.contentHash ?: continue
      // 処理の間に同じ原本の仕事が積まれても失わないよう、先に消してから状態を読む（途中で止まった分は、起動時の突き合わせが積み直す）。
      outbox.removeOriginal(hash)
      var result = StorageCheckResult.FAILED
      try {
        result = sync(config, hash)
      } catch (e: CancellationException) {
        outbox.addOriginal(hash, Date.from(clock.instant()))
        throw e
      } catch (e: Exception) {
        logger.w("Failed to sync an original: ${e.javaClass.simpleName}")
      }
      if (result != StorageCheckResult.OK) {
        outbox.addOriginal(hash, Date.from(clock.instant()))
        logger.w("Failed to sync an original: $result")
        done = false
        // 通信や鍵の問題は次の原本でも同じなので、そこでやめる。
        if (result != StorageCheckResult.FAILED) break
      }
    }
    return done
  }

  private suspend fun sync(config: OriginalStorageConfig, hash: String): StorageCheckResult {
    val original = originals.find(hash) ?: return StorageCheckResult.OK
    val used = originals.isUsed(hash)
    val copy = files.originalFile(hash)
    if (original.state == OriginalEntity.STATE_SENT) {
      if (used) {
        // 同じ写真を足し直した分の写しは、キャッシュに回す。
        if (copy.isFile) cache.put(hash, copy)
        return StorageCheckResult.OK
      }
      val key = original.key ?: return StorageCheckResult.OK.also { originals.delete(hash) }
      val moved = storage.moveToTrash(config, key)
      if (moved == StorageCheckResult.OK) forget(hash)
      return moved
    }
    // 写しが無い（書き出しを別の端末で読み込んだ など）ものは、送れない。
    if (!copy.isFile) {
      originals.delete(hash)
      return StorageCheckResult.OK
    }
    val bytes = copy.readBytes()
    val key = original.key ?: originalKey(original.takenAt?.toInstant(), ZoneId.systemDefault(), hash, bytes)
    val result = storage.upload(config, key, bytes, trash = !used)
    if (result != StorageCheckResult.OK) return result
    if (used) {
      originals.setSent(hash, key)
      cache.put(hash, copy)
    } else {
      forget(hash)
    }
    return result
  }

  /** ごみ箱に入れた原本の控えを消す。入れている間に同じ写真が足し直されていたら、写しがあれば送り直す。 */
  private suspend fun forget(hash: String) {
    cache.delete(hash)
    if (originals.isUsed(hash) && files.originalFile(hash).isFile) {
      originals.setPending(hash)
      outbox.addOriginal(hash, Date.from(clock.instant()))
    } else {
      originals.delete(hash)
      files.originalFile(hash).delete()
    }
  }
}
