package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceCategoryDao
import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.idOf
import com.pathly.data.local.entity.GooglePlaceWithCategory
import com.pathly.data.local.entity.NamedPlaceRow
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.SmoothedPointEntity
import com.pathly.data.local.entity.StopWithPlace
import com.pathly.domain.model.Geo
import com.pathly.domain.model.GpsPoint
import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.Stop
import com.pathly.domain.place.PlaceAllocation
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所と立ち寄りの窓口が共有する読み出しの処理（→ adr/0049）。名前の解決は `ResolvePlaceNameUseCase`（→ adr/0074）。場所を作るのは場所の確保
 * （`com.pathly.domain.place.PlaceAllocation`）だけ。
 *
 * どれもロックを取らない。呼び出しは書き込みのロック（[SessionWriteLock]）の下で行う。
 */
@Singleton
class PlaceOperations @Inject constructor(
  private val placeDao: PlaceDao,
  private val googlePlaceDao: GooglePlaceDao,
  private val googlePlaceCategoryDao: GooglePlaceCategoryDao,
) {

  /** 表示用の [Place]（Google 情報つき）。場所が無ければ null。 */
  suspend fun placeOf(placeId: Long): Place? = placeDao.getById(placeId)?.toPlace(googlePlaceDao.getWithCategoryByPlace(placeId))

  suspend fun categoryIdOf(category: PlaceCategory?): Long? = googlePlaceCategoryDao.idOf(category)

  /** 同じ場所とみなす距離の矩形に入る場所の、Google 情報つきの行（表示名の解決用。正確な距離は呼び出し側で測る）。 */
  suspend fun namedPlacesNear(latitude: Double, longitude: Double): List<NamedPlaceRow> {
    val bounds = Geo.boundsAround(latitude, longitude, PlaceAllocation.SAME_PLACE_RADIUS_METERS)
    return placeDao.getNamedPlacesInBounds(bounds.minLatitude, bounds.maxLatitude, bounds.minLongitude, bounds.maxLongitude)
  }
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
