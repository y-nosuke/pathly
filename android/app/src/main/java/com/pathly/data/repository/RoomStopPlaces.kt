package com.pathly.data.repository

import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.StopPlaces
import javax.inject.Inject
import javax.inject.Singleton

/** [StopPlaces] の実装（つなぎ）。今の名前の解決（[PlaceOperations.resolvePlace]）を使う。#369 で消す。 */
@Singleton
class RoomStopPlaces @Inject constructor(
  private val placeDao: PlaceDao,
  private val placeResolutionDao: PlaceResolutionDao,
  private val places: PlaceOperations,
) : StopPlaces {

  override suspend fun resolvePlaceIfUnresolved(placeId: PlaceId) {
    if (placeResolutionDao.getByPlace(placeId.value) != null) return
    placeDao.getById(placeId.value)?.let { places.resolvePlace(it) }
  }

  override suspend fun resolveUnresolvedPlaces(trackId: TrackId) {
    // 名前が付かなかった place（オフライン等）はオンライン時にキャッチアップする。
    for (place in placeDao.getUnresolvedPlacesForTrack(trackId.value)) {
      places.resolvePlace(place)
    }
  }
}
