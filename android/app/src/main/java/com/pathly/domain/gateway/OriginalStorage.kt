package com.pathly.domain.gateway

import com.pathly.domain.settings.OriginalStorageConfig
import java.io.File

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

  /** 原本を [key] の名前で送る（[trash] なら、ごみ箱に直接置く）。版ごとの接頭辞は実装が付ける。 */
  suspend fun upload(config: OriginalStorageConfig, key: String, bytes: ByteArray, trash: Boolean = false): StorageCheckResult

  /** [key] の原本をごみ箱に移す。もう無ければ [StorageCheckResult.OK]。 */
  suspend fun moveToTrash(config: OriginalStorageConfig, key: String): StorageCheckResult

  /** [key] の原本を [destination] に取ってくる。失敗したら [destination] は作らない。 */
  suspend fun download(config: OriginalStorageConfig, key: String, destination: File): StorageCheckResult
}
