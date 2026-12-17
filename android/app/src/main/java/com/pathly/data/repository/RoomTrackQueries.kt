package com.pathly.data.repository

import com.pathly.data.local.dao.GpsPointDao
import com.pathly.data.local.dao.GpsTrackDao
import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.entity.GpsPointEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSegments
import com.pathly.util.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [TrackQueries] の実装（Room）。経路は書かない（書くのは経路の集約の Repository → [RoomTrackRepository]）。 */
@Singleton
class RoomTrackQueries @Inject constructor(
  private val gpsTrackDao: GpsTrackDao,
  private val gpsPointDao: GpsPointDao,
  private val smoothedPointDao: SmoothedPointDao,
  private val stopDao: StopDao,
) : TrackQueries {

  private val logger = Logger("RoomTrackQueries")

  /**
   * 履歴一覧。**GPS点はロードしない**（点数は集計、距離は gps_tracks の焼き込み値）。
   * 以前は全経路の全点を読み込み、表示のたびに平滑化して距離を計算し直していた。
   */
  override fun observeTracks(): Flow<List<TrackView>> = combine(
    gpsTrackDao.getTrackListRows(),
    stopDao.observeStopCountsByTrack(),
    stopDao.observeStopCategoriesByTrack(),
    stopDao.observeStopRegionsByTrack(),
  ) { rows, stopCounts, stopCategories, stopRegions ->
    val countByTrack = stopCounts.associate { it.trackId to it.count }
    val categoriesByTrack = stopCategories.groupBy({ it.trackId }) {
      PlaceCategoryFacet.of(it.hasGoogleInfo, it.categoryCode)
    }
    val regionsByTrack = stopRegions.groupBy({ it.trackId }) { PlaceRegion.of(it.countryCode, it.prefecture, it.city) }
    rows.map { row ->
      row.track.toGpsTrack(
        stopCount = countByTrack[row.track.id] ?: 0,
        pointCount = row.pointCount,
        stopCategories = categoriesByTrack[row.track.id].orEmpty().toSet(),
        stopRegions = regionsByTrack[row.track.id].orEmpty().toSet(),
      )
    }
  }
    .onEach { tracks ->
      logger.d("Retrieved ${tracks.size} tracks from local database")
    }
    .catch { exception ->
      logger.e("Failed to retrieve tracks from local database", exception)
      emit(emptyList()) // オフライン時は空リストを返す
    }

  override fun observeActiveTrack(): Flow<TrackView?> = gpsTrackDao.getActiveTrackWithPoints()
    .map { trackWithPoints ->
      trackWithPoints?.let {
        val points = it.points.map { point -> point.toGpsPoint() }
        it.track.toGpsTrack(points)
      }
    }
    .onEach { track ->
      if (track != null) {
        logger.d("Retrieved active track ${track.id} with ${track.points.size} points")
      }
    }
    .catch { exception ->
      logger.e("Failed to retrieve active track", exception)
      emit(null)
    }

  override suspend fun loadTrack(trackId: Uuid): TrackView? {
    return try {
      val trackEntity = gpsTrackDao.getTrackById(trackId) ?: run {
        logger.w("Track with ID $trackId not found")
        return null
      }
      val pointEntities = gpsPointDao.getPointsByTrackIdSync(trackId)

      // 記録が終わったトラックは保存済みの補正後点列を使う（都度計算を避ける）。
      // 記録中は末尾が未確定なので override せず、都度計算で末尾まで表示する。
      val smoothedOverride = if (!trackEntity.isActive) {
        smoothedPointDao.getByTrack(trackId).map { it.toGpsPoint() }.ifEmpty { null }
      } else {
        null
      }

      logger.d("Retrieved track $trackId with ${pointEntities.size} points")
      trackEntity.toGpsTrack(
        points = pointEntities.map { it.toGpsPoint() },
        stopCount = stopDao.countByTrack(trackId),
        smoothedOverride = smoothedOverride,
      )
    } catch (e: Exception) {
      logger.e("Repository operation failed", e)
      null
    }
  }

  override suspend fun loadActiveTrack(): TrackView? {
    return try {
      val activeTrackEntity = gpsTrackDao.getActiveTrack() ?: run {
        logger.d("No active track found")
        return null
      }
      val pointEntities = gpsPointDao.getPointsByTrackIdSync(activeTrackEntity.id)

      logger.d("Retrieved active track ${activeTrackEntity.id} with ${pointEntities.size} points")
      activeTrackEntity.toGpsTrack(pointEntities.map { it.toGpsPoint() })
    } catch (e: Exception) {
      logger.e("Repository operation failed", e)
      null
    }
  }

  // 範囲（座標）はログに出さない（docs/designs/logging.md）。件数だけ残す。
  override suspend fun loadFinishedTrackIdsIn(bounds: GeoBounds): Set<Uuid> {
    val ids = gpsTrackDao.getFinishedTrackIdsInBounds(bounds.south, bounds.west, bounds.north, bounds.east).toSet()
    logger.d("Found ${ids.size} tracks in the map bounds")
    return ids
  }

  override suspend fun loadDisplaySegments(trackId: Uuid): List<List<GpsPoint>>? {
    val saved = smoothedPointDao.getByTrack(trackId)
    if (saved.isNotEmpty()) return TrackSegments.split(saved.map { it.toGpsPoint() })
    // 保存済みが無い（記録中・古い経路）ときだけ、生の点を読んで計算する。
    return loadTrack(trackId)?.smoothedSegments
  }

  override suspend fun loadFinishedTrackIds(): List<Uuid> = gpsTrackDao.getFinishedTrackIds()

  override suspend fun loadFinishedTrackIdsWithoutDistance(): List<Uuid> = gpsTrackDao.getFinishedTrackIdsWithoutDistance()

  override suspend fun hasActiveTrack(): Boolean = gpsTrackDao.getActiveTrack() != null

  private fun GpsTrackEntity.toGpsTrack(
    points: List<GpsPoint> = emptyList(),
    stopCount: Int = 0,
    smoothedOverride: List<GpsPoint>? = null,
    pointCount: Int = points.size,
    stopCategories: Set<PlaceCategoryFacet> = emptySet(),
    stopRegions: Set<PlaceRegion> = emptySet(),
  ): TrackView = TrackView(
    id = this.id,
    startTime = this.startTime,
    endTime = this.endTime,
    isActive = this.isActive,
    name = this.name,
    isFavorite = this.isFavorite,
    stopCount = stopCount,
    stopCategories = stopCategories,
    stopRegions = stopRegions,
    points = points,
    pointCount = pointCount,
    storedDistanceMeters = this.totalDistanceMeters,
    createdAt = this.createdAt,
    updatedAt = this.updatedAt,
    smoothedOverride = smoothedOverride,
  )

  private fun SmoothedPointEntity.toGpsPoint(): GpsPoint = GpsPoint(
    id = this.sourcePointId ?: 0L,
    trackId = this.trackId,
    latitude = this.latitude,
    longitude = this.longitude,
    altitude = null,
    accuracy = 0f,
    speed = null,
    bearing = null,
    timestamp = this.timestamp,
    createdAt = this.createdAt,
  )

  private fun GpsPointEntity.toGpsPoint(): GpsPoint = GpsPoint(
    id = this.id,
    trackId = this.trackId,
    latitude = this.latitude,
    longitude = this.longitude,
    altitude = this.altitude,
    accuracy = this.accuracy,
    speed = this.speed,
    bearing = this.bearing,
    provider = this.provider,
    verticalAccuracyMeters = this.verticalAccuracyMeters,
    speedAccuracyMetersPerSecond = this.speedAccuracyMetersPerSecond,
    bearingAccuracyDegrees = this.bearingAccuracyDegrees,
    mslAltitudeMeters = this.mslAltitudeMeters,
    mslAltitudeAccuracyMeters = this.mslAltitudeAccuracyMeters,
    elapsedRealtimeNanos = this.elapsedRealtimeNanos,
    isMock = this.isMock,
    extrasJson = this.extrasJson,
    timestamp = this.timestamp,
    createdAt = this.createdAt,
  )
}
