package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.pathly.data.local.entity.TrackPhotoEntity
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

@Dao
interface TrackPhotoDao {

  @Query("SELECT * FROM track_photos WHERE trackId = :trackId ORDER BY takenAt, id")
  fun observeByTrack(trackId: Uuid): Flow<List<TrackPhotoEntity>>

  @Query("SELECT * FROM track_photos WHERE trackId = :trackId ORDER BY takenAt, id")
  suspend fun ofTrack(trackId: Uuid): List<TrackPhotoEntity>

  @Query("SELECT * FROM track_photos WHERE stopId IN (:stopIds)")
  suspend fun ofStops(stopIds: Collection<Uuid>): List<TrackPhotoEntity>

  @Query("UPDATE track_photos SET stopId = :stopId WHERE id IN (:ids)")
  suspend fun setStop(ids: List<Uuid>, stopId: Uuid?)

  @Query("SELECT id FROM track_photos WHERE trackId = :trackId")
  suspend fun idsByTrack(trackId: Uuid): List<Uuid>

  @Query("SELECT EXISTS (SELECT 1 FROM gps_tracks WHERE id = :trackId)")
  suspend fun trackExists(trackId: Uuid): Boolean

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertIgnoringDuplicate(photo: TrackPhotoEntity): Long

  /** 経路があり、同じ写真がまだ無いときだけ入れる（縮小している間に消された経路で、外部キーの違反にしない）。入れたら true。 */
  @Transaction
  suspend fun insertIfTrackExists(photo: TrackPhotoEntity): Boolean = trackExists(photo.trackId) && insertIgnoringDuplicate(photo) != -1L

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
