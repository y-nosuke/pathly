package com.pathly.data.repository

import com.pathly.data.local.dao.GpsPointDao
import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.entity.GpsPointEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackId
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [RecordedPoints] の実装（Room の `gps_points`・`smoothed_points`。どちらも書き足すだけ）。 */
@Singleton
class RoomRecordedPoints @Inject constructor(
  private val gpsPointDao: GpsPointDao,
  private val smoothedPointDao: SmoothedPointDao,
) : RecordedPoints {

  override suspend fun appendRaw(trackId: TrackId, points: List<GpsPoint>) {
    gpsPointDao.insertPoints(points.map { it.toEntity(trackId.value) })
  }

  override suspend fun raw(trackId: TrackId): List<GpsPoint> = gpsPointDao.getPointsByTrackIdSync(trackId.value).map { it.toGpsPoint() }

  override suspend fun smoothedCount(trackId: TrackId): Int = smoothedPointDao.countByTrack(trackId.value)

  override suspend fun smoothedAfter(trackId: TrackId, after: Instant?): List<GpsPoint> {
    val rows = if (after == null) smoothedPointDao.getByTrack(trackId.value) else smoothedPointDao.getByTrackAfter(trackId.value, after.toEpochMilli())
    return rows.map { it.toGpsPoint() }
  }

  override suspend fun appendSmoothed(trackId: TrackId, firstSeq: Int, points: List<GpsPoint>) {
    if (points.isEmpty()) return
    smoothedPointDao.insertAll(points.toSmoothedRows(trackId, firstSeq))
  }

  override suspend fun replaceSmoothed(trackId: TrackId, points: List<GpsPoint>) {
    smoothedPointDao.replaceForTrack(trackId.value, points.toSmoothedRows(trackId, firstSeq = 0))
  }
}

private fun List<GpsPoint>.toSmoothedRows(trackId: TrackId, firstSeq: Int): List<SmoothedPointEntity> = mapIndexed { i, point ->
  SmoothedPointEntity(
    trackId = trackId.value,
    seq = firstSeq + i,
    latitude = point.latitude,
    longitude = point.longitude,
    timestamp = point.timestamp,
    sourcePointId = point.id.takeIf { it != 0L },
  )
}

private fun GpsPoint.toEntity(trackId: Uuid): GpsPointEntity = GpsPointEntity(
  trackId = trackId,
  latitude = latitude,
  longitude = longitude,
  altitude = altitude,
  accuracy = accuracy,
  speed = speed,
  bearing = bearing,
  provider = provider,
  verticalAccuracyMeters = verticalAccuracyMeters,
  speedAccuracyMetersPerSecond = speedAccuracyMetersPerSecond,
  bearingAccuracyDegrees = bearingAccuracyDegrees,
  mslAltitudeMeters = mslAltitudeMeters,
  mslAltitudeAccuracyMeters = mslAltitudeAccuracyMeters,
  elapsedRealtimeNanos = elapsedRealtimeNanos,
  isMock = isMock,
  extrasJson = extrasJson,
  timestamp = timestamp,
)

private fun GpsPointEntity.toGpsPoint(): GpsPoint = GpsPoint(
  id = id,
  trackId = trackId,
  latitude = latitude,
  longitude = longitude,
  altitude = altitude,
  accuracy = accuracy,
  speed = speed,
  bearing = bearing,
  provider = provider,
  verticalAccuracyMeters = verticalAccuracyMeters,
  speedAccuracyMetersPerSecond = speedAccuracyMetersPerSecond,
  bearingAccuracyDegrees = bearingAccuracyDegrees,
  mslAltitudeMeters = mslAltitudeMeters,
  mslAltitudeAccuracyMeters = mslAltitudeAccuracyMeters,
  elapsedRealtimeNanos = elapsedRealtimeNanos,
  isMock = isMock,
  extrasJson = extrasJson,
  timestamp = timestamp,
  createdAt = createdAt,
)
