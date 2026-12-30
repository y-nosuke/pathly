package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pathly.data.local.entity.TrackPhotoEntity
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

@Dao
interface TrackPhotoDao {

  @Query("SELECT * FROM track_photos WHERE trackId = :trackId ORDER BY takenAt, id")
  fun observeByTrack(trackId: Uuid): Flow<List<TrackPhotoEntity>>

  @Query("SELECT * FROM track_photos WHERE trackId IN (:trackIds)")
  suspend fun ofTracks(trackIds: Collection<Uuid>): List<TrackPhotoEntity>

  /** 立ち寄りの指定だけを直す。ほかの列は原本の送信が書くので、行ごと上書きしない。 */
  @Query("UPDATE track_photos SET stopId = :stopId WHERE id = :id")
  suspend fun setStop(id: Uuid, stopId: Uuid?)

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insert(photos: List<TrackPhotoEntity>)

  @Query("SELECT * FROM track_photos WHERE originalState = 'PENDING' ORDER BY takenAt, id")
  suspend fun pendingOriginals(): List<TrackPhotoEntity>

  @Query("SELECT COUNT(*) FROM track_photos WHERE originalState = 'PENDING'")
  fun observePendingOriginalCount(): Flow<Int>

  @Query("UPDATE track_photos SET originalState = :state WHERE id = :id")
  suspend fun setOriginalState(id: Uuid, state: String)

  /** 同じ原本を送り済みなら、その名前。 */
  @Query("SELECT originalKey FROM track_photos WHERE contentHash = :contentHash AND originalKey IS NOT NULL LIMIT 1")
  suspend fun originalKeyOf(contentHash: String): String?

  @Query("UPDATE track_photos SET originalState = 'SENT', originalKey = :key WHERE id = :id")
  suspend fun setOriginalSent(id: Uuid, key: String)

  @Query("DELETE FROM track_photos WHERE id IN (:ids)")
  suspend fun delete(ids: List<Uuid>)
}
