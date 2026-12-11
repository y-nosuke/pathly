package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceDao
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.dao.WishlistFulfillmentDao
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceWithWishlist
import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceRegion
import com.pathly.domain.model.PlaceRegistration
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.Priority
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.WishFulfillment
import com.pathly.domain.model.WishFulfillmentSource
import com.pathly.domain.repository.PlaceRepository
import com.pathly.domain.repository.PlaceSearchRepository
import com.pathly.domain.repository.WishlistRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WishlistRepositoryImpl @Inject constructor(
  private val wishlistFulfillmentDao: WishlistFulfillmentDao,
  private val placeDao: PlaceDao,
  private val googlePlaceDao: GooglePlaceDao,
  private val stopDao: StopDao,
  private val placeRepository: PlaceRepository,
  private val placeSearchRepository: PlaceSearchRepository,
) : WishlistRepository {

  override fun getPlaces(): Flow<List<PlaceListItem>> = placeDao.getPlacesWithWishlist().map { list -> list.map { it.toPlaceListItem() } }

  override suspend fun getPlace(placeId: Long): PlaceListItem? = placeDao.getPlaceWithWishlist(placeId)?.toPlaceListItem()

  // 一覧の Flow から絞る。場所は数百件の規模なので専用クエリを増やさず、
  // 一覧と同じ1本の購読に相乗りさせる（更新の取りこぼしも起きない）。
  override fun observePlace(placeId: Long): Flow<PlaceListItem?> = getPlaces().map { list -> list.firstOrNull { it.place.id == placeId } }

  override fun getVisits(placeId: Long): Flow<List<PlaceVisit>> = stopDao.getVisitsForPlace(placeId).map { list ->
    list.map {
      PlaceVisit(
        trackId = it.trackId,
        outingDate = it.trackStartTime,
        arrivalTime = it.arrivalTime,
        departureTime = it.departureTime,
        note = it.note,
      )
    }
  }

  override fun getWishHistory(placeId: Long): Flow<List<WishFulfillment>> = wishlistFulfillmentDao.observeHistory(placeId).map { list ->
    list.map {
      WishFulfillment(
        id = it.id,
        source = WishFulfillmentSource.valueOf(it.source),
        fulfilledAt = it.fulfilledAt,
        trackId = it.trackId,
        trackName = it.trackName,
        trackStartTime = it.trackStartTime,
      )
    }
  }

  override suspend fun fetchPlaceDetails(googlePlaceId: String): PlaceSearchResult? = placeSearchRepository.fetch(googlePlaceId)

  override suspend fun findOrCreatePlaceForRegistration(
    latitude: Double,
    longitude: Double,
    googlePlaceId: String?,
    forceNewPlace: Boolean,
  ): PlaceRegistration {
    // POI 由来（googlePlaceId あり）は施設の同一性で同定（隣接店を分離・同一POIはまとめる）。
    // forceNewPlace（近接確認で「新規」/ 表示ONでそのまま登録）なら座標同定せず必ず新規。無ければ座標同定にフォールバック。
    val (placeId, alreadyExisted) = when {
      googlePlaceId != null -> placeRepository.findOrCreateByGooglePlaceId(googlePlaceId, latitude, longitude, PlaceSource.USER)
      forceNewPlace -> placeDao.insert(PlaceEntity(latitude = latitude, longitude = longitude, source = PlaceSource.USER.name)) to false
      else -> placeRepository.findOrCreatePlace(latitude, longitude, PlaceSource.USER) to false
    }
    return PlaceRegistration(placeId, alreadyExisted)
  }

  override suspend fun isFacilityNamed(googlePlaceId: String): Boolean {
    val holder = googlePlaceDao.getPlaceIdByGoogleId(googlePlaceId) ?: return false
    return googlePlaceDao.getByPlace(holder)?.name != null
  }

  override suspend fun placeHoldingFacility(googlePlaceId: String, exceptPlaceId: Long): SameFacilityPlace? {
    val holder = googlePlaceDao.getPlaceIdByGoogleId(googlePlaceId)?.takeIf { it != exceptPlaceId } ?: return null
    return SameFacilityPlace(holder, getPlace(holder)?.displayName)
  }

  override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = placeRepository.nearbyPois(latitude, longitude)

  override suspend fun findNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace> = placeRepository.findNearbyPlaces(latitude, longitude)

  private fun PlaceWithWishlist.toPlaceListItem(): PlaceListItem = PlaceListItem(
    place = Place(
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
    planCount = planCount,
  )
}
