package com.pathly.domain.place

import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.testing.uuid
import java.time.Clock
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * テスト用の場所の集約の Repository（メモリ）。保存した姿を写しで持ち、読むたびに新しい写しを返す（DB と同じく、読んだ集約を直しても
 * 保存するまで変わらない）。id は集約を作ったときに振ってある（→ adr/0077）。
 */
class FakePlaceRepository : PlaceRepository {
  private val stored = linkedMapOf<PlaceId, Place>()

  /** テストが前提として置いた場所（[created] から除く）。 */
  private val placed = mutableSetOf<PlaceId>()

  /** 保存した回数（何も書かない操作を確かめる）。 */
  var saveCount = 0
    private set

  /** 今の姿（テストの確かめ用）。 */
  operator fun get(id: Uuid): Place? = stored[PlaceId(id)]?.copy()

  /** テストの前提として置く。 */
  fun put(place: Place) {
    placed += place.id
    stored[place.id] = place.copy()
  }

  /** 操作が新しく作った場所の id（作った順。id は作るときに振るので、テストからは前もって分からない）。 */
  val createdIds: List<Uuid> get() = stored.keys.filter { it !in placed }.map { it.value }

  /** 操作が [index] 番目に新しく作った場所の id。 */
  fun created(index: Int = 0): Uuid = createdIds[index]

  /** ほかの書き込みが消したことにする（Unit of Work の外の出来事を再現するテスト用）。 */
  fun remove(id: PlaceId) {
    stored.remove(id)
  }

  override suspend fun load(id: PlaceId, access: UnitOfWork.Access): Place? = stored[id]?.copy()

  /** 今の場所の一覧（テストの確かめ用）。 */
  val all: List<Place> get() = stored.values.map { it.copy() }

  override fun copyOf(aggregate: Place): Place = aggregate.copy()

  override suspend fun save(aggregate: Place, current: Place?, access: UnitOfWork.Access) {
    saveCount++
    stored[aggregate.id] = aggregate.copy()
  }

  /**
   * 消すときに確かめること（本物の、計画の行が残る場所を消すと落ちる確かめ・確認を遅らせた外部キーの代わり）。
   * 例: `{ id -> check(plans.all.none { ... }) }`。
   */
  var onDelete: (PlaceId) -> Unit = {}

  override suspend fun delete(id: PlaceId, access: UnitOfWork.Access) {
    onDelete(id)
    stored.remove(id)
  }

  private fun Place.copy(): Place = Place(
    id = id,
    anchor = anchor,
    source = source,
    name = name,
    note = note,
    region = region,
    facility = facility,
    resolution = resolution,
    wish = wish,
    visitedMarkedAt = visitedMarkedAt,
    fulfillments = fulfillments,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )
}

/** テスト用の、場所の確保が寄せ先を探す読み出し（[FakePlaceRepository] の今の姿を見る）。 */
class FakePlaceAllocationQueries(private val places: FakePlaceRepository) : PlaceAllocationQueries {

  override suspend fun loadFirstPlaceWithin(center: Coordinate, radiusMeters: Double): PlaceId? = places.all
    .filter { Geo.distanceMeters(it.anchor.latitude, it.anchor.longitude, center.latitude, center.longitude) <= radiusMeters }
    // 本物と同じく、作った順（同じなら id）で最初のもの。
    .minWithOrNull(compareBy({ it.createdAt }, { it.id.value }))?.id

  override suspend fun loadPlacesWithin(center: Coordinate, radiusMeters: Double): List<NearbyPlace> = places.all
    .map { it.toNearbyPlace(center) }
    .filter { it.distanceMeters <= radiusMeters }
    .sortedWith(compareBy({ places.all.first { p -> p.id.value == it.placeId }.createdAt }, { it.placeId }))

  override suspend fun loadPlacesInArea(area: GeoBounds, from: Coordinate): List<NearbyPlace> = places.all
    .filter { area.contains(it.anchor.latitude, it.anchor.longitude) }
    .map { it.toNearbyPlace(from) }

  override suspend fun loadNearbyPlaceHolding(googlePlaceId: String, from: Coordinate): NearbyPlace? = places.all.firstOrNull { it.facility?.googlePlaceId == googlePlaceId }?.toNearbyPlace(from)

  private fun Place.toNearbyPlace(from: Coordinate) = NearbyPlace(
    placeId = id.value,
    name = name?.value ?: facility?.name ?: facility?.address,
    latitude = anchor.latitude,
    longitude = anchor.longitude,
    distanceMeters = Geo.distanceMeters(anchor.latitude, anchor.longitude, from.latitude, from.longitude),
    googlePlaceId = facility?.googlePlaceId,
  )

  override suspend fun loadPlaceHolding(googlePlaceId: String): PlaceId? = places.all.firstOrNull { it.facility?.googlePlaceId == googlePlaceId }?.id
}

/** テスト用の場所の確保（メモリの場所で寄せ先を探す）。 */
fun testPlaceAllocation(places: FakePlaceRepository, clock: Clock): PlaceAllocation = PlaceAllocation(places, FakePlaceAllocationQueries(places), clock)

/** テスト用の立ち寄りの事実（場所 → 立ち寄り）。 */
class FakePlaceStopsQueries : PlaceStopsQueries {
  val stops = mutableMapOf<PlaceId, PlaceStops>()

  override suspend fun loadStopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops> = placeIds.associateWith { stops[it] ?: PlaceStops.NONE }

  override suspend fun loadTracksWithStopsAt(placeId: PlaceId): List<TrackId> = emptyList()
}

/** テスト用の場所（名前・メモ・行きたいなどは引数で）。 */
fun testPlace(
  id: Uuid = uuid(1),
  name: String? = null,
  wish: Wish? = null,
  visitedMarkedAt: Instant? = null,
  fulfillments: List<WishFulfillment> = emptyList(),
  facility: FacilityLink? = null,
  at: Instant = Instant.parse("2026-01-01T00:00:00Z"),
  source: PlaceSource = PlaceSource.USER,
  note: String? = null,
  resolution: FacilityResolution? = null,
  anchor: Coordinate = Coordinate(35.0, 139.0),
): Place = Place(
  id = PlaceId(id),
  anchor = anchor,
  source = source,
  name = com.pathly.domain.shared.PlaceName.of(name),
  note = com.pathly.domain.shared.Note.of(note),
  region = null,
  facility = facility,
  resolution = resolution,
  wish = wish,
  visitedMarkedAt = visitedMarkedAt,
  fulfillments = fulfillments,
  createdAt = at,
  updatedAt = at,
)
