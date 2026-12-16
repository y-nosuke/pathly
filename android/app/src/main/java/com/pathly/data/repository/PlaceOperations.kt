package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.idOf
import com.pathly.data.local.entity.GooglePlaceWithCategory
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.data.local.entity.StopWithPlace
import com.pathly.domain.model.GpsPoint
import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.Stop
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所の行から表示用の [Place] を組み立てる（記録中の立ち寄り中を出す [RoomRecordingQueries] が使う）。ロックを取らない。
 * ファイルの下の変換（立ち寄り・場所・補正の点の行 → domain の型）は、クエリの実装が共有する。
 */
@Singleton
class PlaceOperations @Inject constructor(
  private val placeDao: PlaceDao,
  private val googlePlaceDao: GooglePlaceDao,
) {

  /** 表示用の [Place]（Google 情報つき）。場所が無ければ null。 */
  suspend fun placeOf(placeId: Long): Place? = placeDao.getById(placeId)?.toPlace(googlePlaceDao.getWithCategoryByPlace(placeId))
}

internal fun StopWithPlace.toStop(): Stop = Stop(
  id = stop.id,
  place = place.toPlace(google),
  trackId = stop.trackId,
  arrivalTime = stop.arrivalTime,
  departureTime = stop.departureTime,
  note = stop.note,
)

internal fun PlaceEntity.toPlace(google: GooglePlaceWithCategory?): Place = Place(
  id = id,
  name = name,
  // ドメインの Place が持つのは**表示座標**（Google の代表点 → 無ければアンカー）。
  // 同定に使うアンカーは PlaceEntity 側にだけ置く（→ adr/0023）。
  latitude = google?.google?.latitude ?: latitude,
  longitude = google?.google?.longitude ?: longitude,
  note = note,
  googleName = google?.google?.name,
  googleAddress = google?.google?.address,
  category = google?.category?.let { PlaceCategory(it.code, it.displayName) },
  googlePlaceId = google?.google?.googlePlaceId,
  createdAt = createdAt,
  updatedAt = updatedAt,
)

internal fun SmoothedPointEntity.toGpsPoint(): GpsPoint = GpsPoint(
  id = sourcePointId ?: 0L,
  trackId = trackId,
  latitude = latitude,
  longitude = longitude,
  altitude = null,
  accuracy = 0f,
  speed = null,
  bearing = null,
  timestamp = timestamp,
  createdAt = createdAt,
)
