package com.pathly.data.repository

import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.PlaceResolutionDao
import com.pathly.data.local.entity.RegisteredPlaceRow
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.Geo
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPending
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.StopDetector
import com.pathly.domain.repository.PlaceRepository
import com.pathly.util.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaceRepositoryImpl @Inject constructor(
  private val placeDao: PlaceDao,
  private val placeResolutionDao: PlaceResolutionDao,
  private val placesNameResolver: PlacesNameResolver,
  private val places: PlaceOperations,
  private val session: PlaceStopSession,
) : PlaceRepository {

  private val logger = Logger("PlaceRepositoryImpl")

  private val mutex get() = session.mutex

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

  override suspend fun resolveUnresolvedNames(trackId: Long): Int {
    try {
      return mutex.withLock {
        // 手動再取得: googlePlaceId が無い place を対象に（NoMatch・過去失敗も）叩き直す。
        var skipped = 0
        for (place in placeDao.getPlacesWithoutGoogleIdForTrack(trackId)) {
          if (places.resolvePlace(place).skippedByConflict) skipped++
        }
        skipped
      }
    } catch (e: Exception) {
      logger.e("resolveUnresolvedNames failed for track $trackId", e)
      return 0
    }
  }

  /**
   * 例外はここで握らず呼び出し元へ返す。再試行するかどうかは呼び出し元（WorkManager）の判断で、
   * ここで飲んでしまうと「失敗したのに成功として扱われる」ため。
   */
  override suspend fun resolveAllUnresolvedNames() {
    // 未解決（place_resolutions 行が無い）立ち寄り場所を全経路から拾い、オンライン時のみ解決する。
    // resolvePlace はオフラインで NotAttempted（行を残さない）＝再訪時にまた拾えるので安全。
    val unresolved = mutex.withLock { placeDao.getUnresolvedPlaces() }
    if (unresolved.isEmpty()) return
    logger.i("Catching up ${unresolved.size} unresolved places")
    for (place in unresolved) {
      mutex.withLock { places.resolvePlace(place) }
    }
  }

  override fun observeSameFacilityPending(trackId: Long): Flow<List<SameFacilityPending>> = placeDao.observeSameFacilityPendingForTrack(trackId).map { rows ->
    rows.map { SameFacilityPending(it.placeId, it.placeName, SameFacilityPlace(it.otherPlaceId, it.otherName)) }
  }

  override suspend fun keepAsSeparatePlace(placeId: Long) {
    placeResolutionDao.keepSeparate(placeId)
    logger.i("Kept place $placeId separate from the place of the same facility")
  }

  override suspend fun refreshLiveStopPlace(placeId: Long) {
    mutex.withLock {
      val current = session.currentStop.value ?: return@withLock
      if (current.place.id != placeId) return@withLock
      places.placeOf(placeId)?.let { session.currentStop.value = current.copy(place = it) }
    }
  }

  override suspend fun findOrCreatePlace(latitude: Double, longitude: Double, source: PlaceSource): Long = places.findOrCreatePlace(latitude, longitude, source)

  override suspend fun findOrCreateByGooglePlaceId(
    googlePlaceId: String,
    latitude: Double,
    longitude: Double,
    source: PlaceSource,
  ): Pair<Long, Boolean> = places.findOrCreateByGooglePlaceId(googlePlaceId, latitude, longitude, source)
}
