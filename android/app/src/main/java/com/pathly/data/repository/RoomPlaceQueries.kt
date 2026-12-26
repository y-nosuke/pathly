package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.PlaceWithWishlist
import com.pathly.data.local.entity.RegisteredPlaceRow
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.NamedPlace
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPending
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.recording.StopDetector
import com.pathly.domain.shared.Geo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [PlaceQueries] の実装（Room）。場所は書かない（書くのは場所の集約の Repository → [RoomPlaceRepository]）。 */
@Singleton
class RoomPlaceQueries @Inject constructor(
  private val wishlistFulfillmentDao: WishlistFulfillmentDao,
  private val placeDao: PlaceDao,
  private val googlePlaceDao: GooglePlaceDao,
  private val stopDao: StopDao,
) : PlaceQueries {

  override fun observePlaces(): Flow<List<PlaceListItem>> = placeDao.getPlacesWithWishlist().map { list -> list.map { it.toPlaceListItem() } }

  // 一覧の Flow から絞る。場所は数百件の規模なので専用クエリを増やさず、
  // 一覧と同じ1本の購読に相乗りさせる（更新の取りこぼしも起きない）。
  override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = observePlaces().map { list -> list.firstOrNull { it.place.id == placeId } }

  override fun observeVisits(placeId: Uuid): Flow<List<PlaceVisit>> = stopDao.getVisitsForPlace(placeId).map { list ->
    list.map {
      PlaceVisit(
        stopId = it.stopId,
        trackId = it.trackId,
        outingDate = it.trackStartTime,
        trackName = it.trackName,
        arrivalTime = it.arrivalTime,
        departureTime = it.departureTime,
        note = it.note,
      )
    }
  }

  override fun observeWishHistory(placeId: Uuid): Flow<List<WishHistoryEntry>> = wishlistFulfillmentDao.observeHistory(placeId).map { list ->
    list.map {
      WishHistoryEntry(
        id = it.id,
        source = WishFulfillmentSource.valueOf(it.source),
        fulfilledAt = it.fulfilledAt,
        stopId = it.stopId,
        trackId = it.trackId,
        trackName = it.trackName,
        trackStartTime = it.trackStartTime,
        wishedAt = it.wishedAt,
        priority = Priority.fromValue(it.priority),
      )
    }
  }

  override fun observeRegisteredPlaces(): Flow<List<RegisteredPlace>> = placeDao.observeRegisteredPlaces().map { rows ->
    rows.map { it.toRegisteredPlace() }
  }

  override fun observeUnresolvedCountForTrack(trackId: Uuid): Flow<Int> = placeDao.countPlacesWithoutGoogleIdForTrack(trackId)

  override fun observeSameFacilityPending(trackId: Uuid): Flow<List<SameFacilityPending>> = placeDao.observeSameFacilityPendingForTrack(trackId).map { rows ->
    rows.map { SameFacilityPending(it.placeId, it.placeName, SameFacilityPlace(it.otherPlaceId, it.otherName)) }
  }

  override suspend fun loadNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace> = loadPlacesAround(latitude, longitude, StopDetector.RADIUS_METERS).map { it.place }

  override suspend fun loadPlacesAround(latitude: Double, longitude: Double, radiusMeters: Double): List<PlaceWithDistance> {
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

  override suspend fun isFacilityNamed(googlePlaceId: String): Boolean {
    val holder = googlePlaceDao.getPlaceIdByGoogleId(googlePlaceId) ?: return false
    return googlePlaceDao.getByPlace(holder)?.name != null
  }

  override suspend fun loadPlaceHoldingFacility(googlePlaceId: String, exceptPlaceId: Uuid): SameFacilityPlace? {
    val holder = googlePlaceDao.getPlaceIdByGoogleId(googlePlaceId)?.takeIf { it != exceptPlaceId } ?: return null
    return loadNamedPlace(holder)
  }

  override suspend fun loadNamedPlace(placeId: Uuid): SameFacilityPlace? = placeDao.getPlaceWithWishlist(placeId)?.let { SameFacilityPlace(placeId, it.toPlaceListItem().displayName) }

  // 近傍だけを Google 情報つきの 1 クエリで取る（場所ごとに google_places を引き直さない）。
  override suspend fun loadNamedPlacesNear(latitude: Double, longitude: Double): List<NamedPlace> {
    val bounds = Geo.boundsAround(latitude, longitude, PlaceAllocation.SAME_PLACE_RADIUS_METERS)
    return placeDao.getNamedPlacesInBounds(bounds.minLatitude, bounds.maxLatitude, bounds.minLongitude, bounds.maxLongitude).map {
      NamedPlace(
        placeId = it.id,
        latitude = it.latitude,
        longitude = it.longitude,
        name = it.name,
        googleName = it.googleName,
        googleAddress = it.googleAddress,
        category = it.category,
        googlePlaceId = it.googlePlaceId,
        googleLatitude = it.googleLatitude,
        googleLongitude = it.googleLongitude,
      )
    }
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

  private fun PlaceWithWishlist.toPlaceListItem(): PlaceListItem = PlaceListItem(
    place = PlaceView(
      id = id,
      name = name,
      latitude = latitude,
      longitude = longitude,
      note = note,
      googleName = googleName,
      googleAddress = googleAddress,
      category = category,
      googlePlaceId = googlePlaceId,
      createdAt = createdAt,
      updatedAt = updatedAt,
    ),
    wishlistId = wishlistId,
    priority = priority?.let { Priority.fromValue(it) },
    markedVisitedAt = markedVisitedAt,
    visitCount = visitCount,
    lastStopAt = lastStopAt,
    fulfilledWishCount = fulfilledWishCount,
    lastFulfilledAt = lastFulfilledAt,
    region = PlaceRegion.of(regionCountryCode, regionPrefecture, regionCity),
    sameFacility = sameFacilityPlaceId?.let { SameFacilityPlace(it, sameFacilityName) },
  )
}
