package com.pathly.domain.gateway

import com.pathly.domain.settings.OriginalStorageConfig

/** 保存先への接続を確かめた結果。 */
enum class StorageCheckResult {
  OK,

  /** アクセスキー ID かシークレットが違う。 */
  BAD_CREDENTIALS,

  /** 鍵に、このバケットを読み書きする権限が無い。 */
  FORBIDDEN,
  NO_BUCKET,
  UNREACHABLE,
  FAILED,
}

/** 写真の原本の保存先への通信の窓口。 */
interface OriginalStorage {
  /** [config] の保存先に小さなファイルを置いて消し、読み書きできるかを確かめる。 */
  suspend fun check(config: OriginalStorageConfig): StorageCheckResult

  /** 原本を送る。置き場所は中身のハッシュ [contentHash] で決まる。 */
  suspend fun upload(config: OriginalStorageConfig, contentHash: String, bytes: ByteArray): StorageCheckResult
}
