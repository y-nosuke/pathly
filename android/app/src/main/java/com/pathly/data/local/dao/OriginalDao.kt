package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pathly.data.local.entity.OriginalEntity
import kotlinx.coroutines.flow.Flow

/** 写真の原本（`originals` → [OriginalEntity]）の読み書き。 */
@Dao
interface OriginalDao {

  @Query("SELECT * FROM originals WHERE contentHash = :contentHash")
  suspend fun find(contentHash: String): OriginalEntity?

  /** 同じ原本の行があれば何もしない。 */
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insert(original: OriginalEntity)

  @Query("UPDATE originals SET state = 'SENT', `key` = :key WHERE contentHash = :contentHash")
  suspend fun setSent(contentHash: String, key: String)

  @Query("UPDATE originals SET state = 'PENDING', `key` = NULL WHERE contentHash = :contentHash")
  suspend fun setPending(contentHash: String)

  @Query("DELETE FROM originals WHERE contentHash = :contentHash")
  suspend fun delete(contentHash: String)

  /** この原本を使う写真があるか。 */
  @Query("SELECT EXISTS (SELECT 1 FROM track_photos WHERE contentHash = :contentHash)")
  suspend fun isUsed(contentHash: String): Boolean

  @Query("SELECT contentHash FROM originals")
  suspend fun hashes(): List<String>

  @Query("SELECT COUNT(*) FROM originals WHERE state = 'PENDING'")
  fun observePendingCount(): Flow<Int>
}
