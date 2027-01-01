package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.pathly.data.local.entity.GpsPointEntity
import kotlin.uuid.Uuid

@Dao
interface GpsPointDao {

  @Query("SELECT * FROM gps_points WHERE trackId = :trackId ORDER BY timestamp ASC")
  suspend fun getPointsByTrackIdSync(trackId: Uuid): List<GpsPointEntity>

  @Insert
  suspend fun insertPoints(points: List<GpsPointEntity>)
}
