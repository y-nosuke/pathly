package com.pathly.data.repository

import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.entity.RegisteredPlaceRow
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.Geo
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPending
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.StopDetector
import com.pathly.domain.repository.PlaceRepository
import com.pathly.util.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaceRepositoryImpl @Inject constructor(
  private val placeDao: PlaceDao,
  private val placeResolutionDao: PlaceResolutionDao,
  private val placesNameResolver: PlacesNameResolver,
) : PlaceRepository {

  private val logger = Logger("PlaceRepositoryImpl")

  override fun observeRegisteredPlaces(): Flow<List<RegisteredPlace>> = placeDao.observeRegisteredPlaces().map { rows ->
    rows.map { it.toRegisteredPlace() }
  }

  override suspend fun findNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace> = findPlacesAround(latitude, longitude, StopDetector.RADIUS_METERS).map { it.place }

  override suspend fun findPlacesAround(latitude: Double, longitude: Double, radiusMeters: Double): List<PlaceWithDistance> {
    // まず矩形（座標索引が効く）で絞り、そのうえで正確な距離で判定する。
    val bounds = Geo.boundsAround(latitude, longitude, radiusMeters)
    return placeDao.getRegisteredPlacesInBounds(
      bounds.minLatitude,
      bounds.maxLatitude,
      bounds.minLongitude,
      bounds.maxLongitude,
    )
      .map { PlaceWithDistance(it.toRegisteredPlace(), Geo.distanceMeters(it.latitude, it.longitude, latitude, longitude)) }
      .filter { it.distanceMeters <= radiusMeters }
      .sortedBy { it.distanceMeters }
  }

  private fun RegisteredPlaceRow.toRegisteredPlace(): RegisteredPlace = RegisteredPlace(
    placeId = placeId,
    name = name,
    latitude = latitude,
    longitude = longitude,
    isWishlisted = wishlistCount > 0,
    fulfilledWishCount = fulfilledWishCount,
    // 「場所」タブと同じ判定: 立ち寄り記録があるか、手動で訪問済みにしたら訪問済み。
    isVisited = visitCount > 0 || markedVisitedAt != null,
    categoryCode = categoryCode,
    hasGoogleInfo = hasGoogleInfo,
  )

  override fun unresolvedCountForTrack(trackId: Long): Flow<Int> = placeDao.countPlacesWithoutGoogleIdForTrack(trackId)

  override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = placesNameResolver.searchNearbyCandidates(latitude, longitude)

  override fun observeSameFacilityPending(trackId: Long): Flow<List<SameFacilityPending>> = placeDao.observeSameFacilityPendingForTrack(trackId).map { rows ->
    rows.map { SameFacilityPending(it.placeId, it.placeName, SameFacilityPlace(it.otherPlaceId, it.otherName)) }
  }

  override suspend fun keepAsSeparatePlace(placeId: Long) {
    placeResolutionDao.keepSeparate(placeId)
    logger.i("Kept place $placeId separate from the place of the same facility")
  }
}
