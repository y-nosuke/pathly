package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import com.pathly.data.local.entity.StopWeatherEntity
import kotlinx.coroutines.flow.Flow
import java.util.Date
import kotlin.uuid.Uuid

@Dao
interface StopWeatherDao {

  @Query("SELECT w.* FROM stop_weathers w INNER JOIN stops s ON s.id = w.stopId WHERE s.trackId = :trackId")
  fun observeByTrack(trackId: Uuid): Flow<List<StopWeatherEntity>>

  /** 立ち寄りがあるときだけ入れる（取っている間に消された立ち寄りで、外部キーの違反にしない）。 */
  @Query(
    "INSERT OR REPLACE INTO stop_weathers (stopId, hour, latitude, longitude, `condition`, celsius, precipitationMm) " +
      "SELECT :stopId, :hour, :latitude, :longitude, :condition, :celsius, :precipitationMm " +
      "WHERE EXISTS (SELECT 1 FROM stops WHERE id = :stopId)",
  )
  suspend fun upsert(stopId: Uuid, hour: Date, latitude: Double, longitude: Double, condition: String, celsius: Int, precipitationMm: Double)
}
