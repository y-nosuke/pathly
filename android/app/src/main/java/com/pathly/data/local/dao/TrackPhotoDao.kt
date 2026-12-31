package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pathly.data.local.entity.TrackPhotoEntity
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

@Dao
interface TrackPhotoDao {

  /** 経路の写真と、原本の状態（原本の写しを持たない写真は null）。 */
  @Query(
    "SELECT p.*, o.state AS originalState FROM track_photos p LEFT JOIN originals o ON o.contentHash = p.contentHash " +
      "WHERE p.trackId = :trackId ORDER BY p.takenAt IS NULL, p.takenAt, p.position, p.id",
  )
  fun observeByTrack(trackId: Uuid): Flow<List<TrackPhotoWithOriginal>>

  @Query("SELECT * FROM track_photos WHERE trackId IN (:trackIds)")
  suspend fun ofTracks(trackIds: Collection<Uuid>): List<TrackPhotoEntity>

  /** 写真を置いた所を直す（写真の行で後から変わるのはここだけ）。 */
  @Query("UPDATE track_photos SET stopId = :stopId, area = :area, beforePhotoId = :beforePhotoId, position = :position WHERE id = :id")
  suspend fun setPlacement(id: Uuid, stopId: Uuid?, area: String?, beforePhotoId: Uuid?, position: Int)

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insert(photos: List<TrackPhotoEntity>)

  @Query("DELETE FROM track_photos WHERE id IN (:ids)")
  suspend fun delete(ids: List<Uuid>)
}

/** [TrackPhotoDao.observeByTrack] の 1 行。 */
data class TrackPhotoWithOriginal(
  @Embedded val photo: TrackPhotoEntity,
  val originalState: String?,
)
