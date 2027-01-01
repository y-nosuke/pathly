package com.pathly.data.repository

import com.pathly.data.local.dao.GooglePlaceCategoryDao
import com.pathly.data.local.dao.NamedPlaceAnchorRow
import com.pathly.data.local.dao.PlaceAggregateDao
import com.pathly.data.local.dao.idOf
import com.pathly.data.local.entity.GoogleMapPoiEntity
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GooglePlaceWithCategory
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.VisitedPlaceEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityResolution
import com.pathly.domain.place.MapPoi
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.Priority
import com.pathly.domain.place.StopFact
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 場所の集約の Repository の実装（Room の 7 表 → docs/designs/domain-model.md の「場所」）。
 * 場所の読み出し（画面・近くの場所・確認待ち）は [RoomPlaceQueries] で、集約は通さない。
 *
 * - 読むのは場所の id の一覧でまとめて（表ごとに 1 回）。
 * - 保存は丸ごとの姿を書くが、**Unit of Work が渡す DB の今の姿と比べて、変わった行だけ書く**（DB を読み直さない。変わらない行・列に触らない。
 *   施設の業種のマスタも、施設が変わったときだけ引く）。
 * - Entity は今の列の型のまま。値オブジェクト・id の型との変換はここで行う。
 */
@Singleton
class RoomPlaceRepository @Inject constructor(
  private val dao: PlaceAggregateDao,
  private val googlePlaceCategoryDao: GooglePlaceCategoryDao,
) : PlaceRepository {

  override suspend fun load(id: PlaceId, access: UnitOfWork.Access): Place? = loadAll(listOf(id), access).firstOrNull()

  override suspend fun loadAll(ids: Collection<PlaceId>, access: UnitOfWork.Access): List<Place> = readRows(ids.map { it.value }.distinct()).map { it.toPlace() }

  override fun copyOf(aggregate: Place): Place = with(aggregate) {
    Place(
      id = id,
      anchor = anchor,
      source = source,
      name = name,
      note = note,
      region = region,
      facility = facility,
      mapPois = mapPois,
      resolution = resolution,
      wish = wish,
      visitedMarkedAt = visitedMarkedAt,
      fulfillments = fulfillments,
      createdAt = createdAt,
      updatedAt = updatedAt,
    )
  }

  override suspend fun save(aggregate: Place, stored: Place?, access: UnitOfWork.Access) {
    val placeId = aggregate.id.value

    val place = aggregate.toPlaceEntity()
    when {
      stored == null -> dao.insertPlace(place)
      stored.toPlaceEntity() != place -> dao.updatePlace(place)
    }

    val facility = aggregate.facility
    if (facility != stored?.facility) {
      if (facility == null) {
        dao.deleteGooglePlace(placeId)
      } else {
        dao.upsertGooglePlace(facility.toEntity(placeId, googlePlaceCategoryDao.idOf(facility.category)))
      }
    }

    if (aggregate.mapPois != stored?.mapPois.orEmpty()) {
      dao.deleteMapPois(placeId)
      dao.insertMapPois(aggregate.mapPois.map { GoogleMapPoiEntity(it.id, placeId, it.name) })
    }

    val resolution = aggregate.resolution
    if (resolution != stored?.resolution) {
      if (resolution == null) dao.deleteResolution(placeId) else dao.upsertResolution(resolution.toEntity(placeId))
    }

    saveWish(placeId, aggregate.wish, stored?.wish)

    val markedAt = aggregate.visitedMarkedAt
    if (markedAt != stored?.visitedMarkedAt) {
      dao.deleteVisitedMark(placeId)
      if (markedAt != null) dao.insertVisitedMark(VisitedPlaceEntity(placeId = placeId, markedAt = Date.from(markedAt)))
    }

    saveFulfillments(placeId, aggregate.fulfillments, stored?.fulfillments.orEmpty())
  }

  /**
   * 場所を消す（集約の中の行は CASCADE で一緒に消える）。**計画の行が残っていたら例外**にする（付け替える・消すポリシーの漏れ）。
   * 計画の行の外部キーは確認を遅らせているのでコミットでも落ちるが、どの場所で漏れたかを早く・はっきり出すため、ここで確かめる。
   */
  override suspend fun delete(id: PlaceId, access: UnitOfWork.Access) {
    check(dao.countPlanItemsAt(id.value) == 0) { "計画の行が残っている場所は消せない（place=${id.value}）" }
    dao.deletePlace(id.value)
  }

  private suspend fun saveWish(placeId: Uuid, wish: Wish?, stored: Wish?) {
    when {
      wish == null -> if (stored != null) dao.deleteWish(placeId)

      // 同じ行（優先度を変えた など）。行の id はそのまま。
      wish.rowId == stored?.rowId -> if (wish != stored) dao.updateWish(wish.toEntity(placeId))

      // 新しい回（入れた・戻した）か、控えから戻す行。前の回の行は消す（1 つの場所に 1 件 → wishlist.placeId は UNIQUE）。
      else -> {
        if (stored != null) dao.deleteWish(placeId)
        dao.insertWish(wish.toEntity(placeId))
      }
    }
  }

  private suspend fun saveFulfillments(placeId: Uuid, now: List<WishFulfillment>, stored: List<WishFulfillment>) {
    val storedById = stored.associateBy { it.rowId }
    val kept = now.mapTo(HashSet()) { it.rowId }
    val removed = storedById.keys.filter { it !in kept }
    if (removed.isNotEmpty()) dao.deleteFulfillments(removed)
    val changed = now.filter { it.rowId in storedById && it != storedById[it.rowId] }.map { it.toEntity(placeId) }
    if (changed.isNotEmpty()) dao.updateFulfillments(changed)
    // DB に無い id（新しい回・控えから戻す回）なら入れる。
    val added = now.filter { it.rowId !in storedById }.map { it.toEntity(placeId) }
    if (added.isNotEmpty()) dao.insertFulfillments(added)
  }

  // ---- 読む ----

  /** 1 つの場所の行一式。 */
  private class Rows(
    val place: PlaceEntity,
    val google: GooglePlaceWithCategory?,
    val mapPois: List<GoogleMapPoiEntity>,
    val resolution: PlaceResolutionEntity?,
    val wish: WishlistEntity?,
    val visited: VisitedPlaceEntity?,
    val fulfillments: List<WishlistFulfillmentEntity>,
  )

  private suspend fun readRows(placeIds: List<Uuid>): List<Rows> {
    if (placeIds.isEmpty()) return emptyList()
    val places = placeIds.chunkedQuery { dao.places(it) }
    if (places.isEmpty()) return emptyList()
    val ids = places.map { it.id }
    val google = ids.chunkedQuery { dao.googlePlaces(it) }.associateBy { it.google.placeId }
    val mapPois = ids.chunkedQuery { dao.mapPois(it) }.groupBy { it.placeId }
    val resolutions = ids.chunkedQuery { dao.resolutions(it) }.associateBy { it.placeId }
    val wishes = ids.chunkedQuery { dao.wishes(it) }.associateBy { it.placeId }
    val visited = ids.chunkedQuery { dao.visitedMarks(it) }.associateBy { it.placeId }
    val fulfillments = ids.chunkedQuery { dao.fulfillments(it) }.groupBy { it.placeId }
    return places.map { p ->
      Rows(p, google[p.id], mapPois[p.id].orEmpty(), resolutions[p.id], wishes[p.id], visited[p.id], fulfillments[p.id].orEmpty().sortedWith(compareBy({ it.wishedAt }, { it.id })))
    }
  }

  private fun Rows.toPlace(): Place = Place(
    id = PlaceId(place.id),
    anchor = Coordinate(place.latitude, place.longitude),
    source = PlaceSource.valueOf(place.source),
    name = PlaceName.of(place.name),
    note = Note.of(place.note),
    region = place.regionResolvedAt?.let {
      Place.ResolvedRegion(PlaceRegion(place.countryCode, place.prefecture, place.city), it.toInstant())
    },
    facility = google?.toFacilityLink(),
    mapPois = mapPois.map { MapPoi(it.mapPoiId, it.name) },
    resolution = resolution?.let { FacilityResolution(it.resolvedAt.toInstant(), it.sameFacilityGooglePlaceId, it.keptSeparate) },
    wish = wish?.let { Wish(it.id, Priority.fromValue(it.priority), it.createdAt.toInstant(), it.updatedAt.toInstant()) },
    visitedMarkedAt = visited?.markedAt?.toInstant(),
    fulfillments = fulfillments.map {
      WishFulfillment(
        rowId = it.id,
        priority = Priority.fromValue(it.priority),
        wishedAt = it.wishedAt.toInstant(),
        fulfilledAt = it.fulfilledAt?.toInstant(),
        source = WishFulfillmentSource.valueOf(it.source),
        stopId = it.stopId?.let(::StopId),
      )
    },
    createdAt = place.createdAt.toInstant(),
    updatedAt = place.updatedAt.toInstant(),
  )

  private fun GooglePlaceWithCategory.toFacilityLink(): FacilityLink = FacilityLink(
    googlePlaceId = google.googlePlaceId,
    name = google.name,
    address = google.address,
    category = category?.let { PlaceCategory(it.code, it.displayName) },
    coordinate = google.latitude?.let { lat -> google.longitude?.let { lng -> Coordinate(lat, lng) } },
  )

  // ---- 書く ----

  private fun Place.toPlaceEntity(): PlaceEntity = PlaceEntity(
    id = id.value,
    name = name?.value,
    latitude = anchor.latitude,
    longitude = anchor.longitude,
    note = note?.value,
    source = source.name,
    createdAt = Date.from(createdAt),
    updatedAt = Date.from(updatedAt),
    prefecture = region?.region?.prefecture,
    city = region?.region?.city,
    regionResolvedAt = region?.resolvedAt?.let(Date::from),
    countryCode = region?.region?.countryCode,
  )

  private fun FacilityLink.toEntity(placeId: Uuid, categoryId: Uuid?): GooglePlaceEntity = GooglePlaceEntity(
    placeId = placeId,
    googlePlaceId = googlePlaceId,
    name = name,
    address = address,
    categoryId = categoryId,
    latitude = coordinate?.latitude,
    longitude = coordinate?.longitude,
  )

  private fun FacilityResolution.toEntity(placeId: Uuid): PlaceResolutionEntity = PlaceResolutionEntity(placeId, Date.from(resolvedAt), sameFacilityGooglePlaceId, keptSeparate)

  private fun Wish.toEntity(placeId: Uuid): WishlistEntity = WishlistEntity(
    id = rowId,
    placeId = placeId,
    priority = priority.value,
    createdAt = Date.from(wishedAt),
    updatedAt = Date.from(updatedAt),
  )

  private fun WishFulfillment.toEntity(placeId: Uuid): WishlistFulfillmentEntity = WishlistFulfillmentEntity(
    id = rowId,
    placeId = placeId,
    priority = priority.value,
    wishedAt = Date.from(wishedAt),
    fulfilledAt = fulfilledAt?.let(Date::from),
    source = source.name,
    stopId = stopId?.value,
  )
}

/** 場所の集約が判断に使う、立ち寄りの事実の読み出し（→ [PlaceStopsQueries]）。 */
@Singleton
class RoomPlaceStopsQueries @Inject constructor(private val dao: PlaceAggregateDao) : PlaceStopsQueries {

  override suspend fun loadStopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops> {
    val ids = placeIds.map { it.value }.distinct()
    val byPlace = ids.chunkedQuery { dao.stopArrivals(it) }.groupBy { it.placeId }
    return ids.associate { id ->
      PlaceId(id) to (byPlace[id]?.let { rows -> PlaceStops(rows.map { StopFact(StopId(it.id), it.arrivalTime.toInstant()) }) } ?: PlaceStops.NONE)
    }
  }

  override suspend fun loadTracksWithStopsAt(placeId: PlaceId): List<TrackId> = dao.trackIdsWithStopsAt(placeId.value).map(::TrackId)
}

/** 場所の確保が寄せ先を探す読み出し（→ [PlaceAllocationQueries]）。 */
@Singleton
class RoomPlaceAllocationQueries @Inject constructor(private val dao: PlaceAggregateDao) : PlaceAllocationQueries {

  override suspend fun loadNearestPlaceWithin(center: Coordinate, radiusMeters: Double): PlaceId? {
    val bounds = Geo.boundsAround(center.latitude, center.longitude, radiusMeters)
    // 問い合わせは作った順なので、同じ距離なら古い方が残る。
    return dao.anchorsInBounds(bounds.minLatitude, bounds.maxLatitude, bounds.minLongitude, bounds.maxLongitude)
      .map { it to Geo.distanceMeters(it.latitude, it.longitude, center.latitude, center.longitude) }
      .filter { (_, distance) -> distance <= radiusMeters }
      .minByOrNull { (_, distance) -> distance }
      ?.let { (row, _) -> PlaceId(row.id) }
  }

  override suspend fun loadPlacesWithin(center: Coordinate, radiusMeters: Double): List<NearbyPlace> {
    val bounds = Geo.boundsAround(center.latitude, center.longitude, radiusMeters)
    return dao.namedAnchorsInBounds(bounds.minLatitude, bounds.maxLatitude, bounds.minLongitude, bounds.maxLongitude)
      .map { it.toNearbyPlace(center) }
      .filter { it.distanceMeters <= radiusMeters }
      .sortedBy { it.distanceMeters }
  }

  override suspend fun loadPlacesInArea(area: GeoBounds, from: Coordinate): List<NearbyPlace> {
    // 東経 180 度をまたぐ範囲は、東と西の 2 つに分けて引く。
    val lngRanges = if (area.crossesAntimeridian) listOf(area.west to 180.0, -180.0 to area.east) else listOf(area.west to area.east)
    return lngRanges.flatMap { (west, east) -> dao.namedAnchorsInBounds(area.south, area.north, west, east) }
      .map { it.toNearbyPlace(from) }
  }

  override suspend fun loadNearbyPlace(placeId: PlaceId, from: Coordinate): NearbyPlace? = dao.namedAnchor(placeId.value)?.toNearbyPlace(from)

  override suspend fun loadPlaceHolding(googlePlaceId: String): PlaceId? = dao.placeIdHolding(googlePlaceId)?.let(::PlaceId)

  override suspend fun loadPlaceHoldingMapPoi(mapPoiId: String): PlaceId? = dao.placeIdHoldingMapPoi(mapPoiId)?.let(::PlaceId)
}

private fun NamedPlaceAnchorRow.toNearbyPlace(from: Coordinate) = NearbyPlace(
  placeId = id,
  name = name,
  latitude = latitude,
  longitude = longitude,
  distanceMeters = Geo.distanceMeters(latitude, longitude, from.latitude, from.longitude),
  googlePlaceId = googlePlaceId,
)

/** `IN (...)` に渡す値の数を、SQLite の変数の上限より十分小さく分けて問い合わせる。 */
private suspend fun <T> List<Uuid>.chunkedQuery(query: suspend (List<Uuid>) -> List<T>): List<T> = if (size <= IN_CHUNK) query(this) else chunked(IN_CHUNK).flatMap { query(it) }

private const val IN_CHUNK = 500
