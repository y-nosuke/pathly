package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.pathly.data.local.entity.RecordingEntity
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

/**
 * 記録中の集約（`recordings`）の問い合わせ。書くのは `RoomRecordingRepository` だけ（Unit of Work の中）、
 * 読み出しは `RoomRecordingQueries`。
 */
@Dao
interface RecordingDao {

  @Query("SELECT * FROM recordings WHERE trackId = :trackId")
  suspend fun get(trackId: Uuid): RecordingEntity?

  @Query("SELECT * FROM recordings WHERE trackId IN (:trackIds)")
  suspend fun getAll(trackIds: List<Uuid>): List<RecordingEntity>

  @Upsert
  suspend fun upsert(recording: RecordingEntity)

  @Insert
  suspend fun insert(recording: RecordingEntity)

  @Query("DELETE FROM recordings WHERE trackId = :trackId")
  suspend fun delete(trackId: Uuid)

  /** 記録中の経路（記録の集約がある経路）。1 本のはずだが、古い順に並べて返す。 */
  @Query("SELECT r.trackId FROM recordings r INNER JOIN gps_tracks t ON t.id = r.trackId ORDER BY t.startTime ASC, r.trackId ASC")
  suspend fun trackIds(): List<Uuid>

  /** [placeIds] のうち、記録中の滞在（検出・手で始めたもの）が使っている場所。 */
  @Query(
    "SELECT detectedPlaceId FROM recordings WHERE detectedPlaceId IN (:placeIds) " +
      "UNION SELECT manualPlaceId FROM recordings WHERE manualPlaceId IN (:placeIds)",
  )
  suspend fun heldPlaceIds(placeIds: List<Uuid>): List<Uuid>

  /** [placeId] の場所を使っている記録中の経路。 */
  @Query("SELECT trackId FROM recordings WHERE detectedPlaceId = :placeId OR manualPlaceId = :placeId")
  suspend fun trackIdsHolding(placeId: Uuid): List<Uuid>

  /**
   * 記録の集約を、立ち寄り中の場所の名前・施設の変化と一緒に見張る。場所の表を結ぶのは、名前を変えたときにも流し直すため
   * （行の中身は使わず、受け手が場所を読み直す）。
   */
  @Query(
    "SELECT recordings.* FROM recordings " +
      "LEFT JOIN places ON places.id = COALESCE(recordings.manualPlaceId, recordings.detectedPlaceId) " +
      "LEFT JOIN google_places ON google_places.placeId = places.id " +
      "ORDER BY recordings.trackId ASC",
  )
  fun observeWithPlaces(): Flow<List<RecordingEntity>>
}
