package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.pathly.data.local.entity.GpsPointEntity
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

@Dao
interface GpsPointDao {

  @Query("SELECT * FROM gps_points WHERE trackId = :trackId ORDER BY timestamp ASC")
  fun getPointsByTrackId(trackId: Uuid): Flow<List<GpsPointEntity>>

  @Query("SELECT * FROM gps_points WHERE trackId = :trackId ORDER BY timestamp ASC")
  suspend fun getPointsByTrackIdSync(trackId: Uuid): List<GpsPointEntity>

  /** その経路の最新の生点（現在地の即時判定に使う。補正の確定ラグを待たない）。 */
  @Query("SELECT * FROM gps_points WHERE trackId = :trackId ORDER BY timestamp DESC LIMIT 1")
  suspend fun getLatestPoint(trackId: Uuid): GpsPointEntity?

  @Insert
  suspend fun insertPoint(point: GpsPointEntity): Long

  @Insert
  suspend fun insertPoints(points: List<GpsPointEntity>)

  @Query("SELECT COUNT(*) FROM gps_points")
  suspend fun getPointCount(): Int
}
