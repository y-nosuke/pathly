package com.pathly.domain.place

import com.pathly.domain.model.Geo
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import java.time.Clock
import java.time.Instant

/**
 * テスト用の場所の集約の Repository（メモリ）。保存した姿を写しで持ち、読むたびに新しい写しを返す（DB と同じく、読んだ集約を直しても
 * 保存するまで変わらない）。行の id の無い行きたい・履歴には、保存のときに id を振る。
 *
 * @param firstId 新しい場所に振る最初の id（置いた場所の id より大きければ、その次から振る）。
 */
class FakePlaceRepository(firstId: Long = 1L) : PlaceRepository {
  private val stored = linkedMapOf<PlaceId, Place>()
  private var nextRowId = 1000L

  /** 保存した回数（何も書かない操作を確かめる）。 */
  var saveCount = 0
    private set

  /** 今の姿（テストの確かめ用）。 */
  operator fun get(id: Long): Place? = stored[PlaceId(id)]?.copy()

  /** テストの前提として置く。 */
  fun put(place: Place) {
    stored[place.id] = place.copy()
  }

  /** ほかの書き込みが消したことにする（Unit of Work の外の出来事を再現するテスト用）。 */
  fun remove(id: PlaceId) {
    stored.remove(id)
  }

  override suspend fun load(id: PlaceId, access: UnitOfWork.Access): Place? = stored[id]?.copy()

  /** 振った最後の id（本物の `sqlite_sequence` の代わり。消した id を使い直さない）。 */
  private var lastId = firstId - 1

  override suspend fun nextId(issued: Set<PlaceId>, access: UnitOfWork.Access): PlaceId {
    lastId = maxOf(lastId, stored.keys.maxOfOrNull { it.value } ?: 0L, issued.maxOfOrNull { it.value } ?: 0L)
    return PlaceId(lastId + 1)
  }

  /** 今の場所の一覧（テストの確かめ用）。 */
  val all: List<Place> get() = stored.values.map { it.copy() }

  override fun copyOf(aggregate: Place): Place = aggregate.copy()

  override suspend fun save(aggregate: Place, current: Place?, access: UnitOfWork.Access): PlaceId {
    saveCount++
    stored[aggregate.id] = aggregate.copy(assignRowIds = true)
    return aggregate.id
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

  private fun Place.copy(assignRowIds: Boolean = false): Place = Place(
    id = id,
    anchor = anchor,
    source = source,
    name = name,
    note = note,
    region = region,
    facility = facility,
    resolution = resolution,
    wish = wish?.let { if (assignRowIds && it.rowId == null) it.copy(rowId = nextRowId++) else it },
    visitedMarkedAt = visitedMarkedAt,
    fulfillments = fulfillments.map { if (assignRowIds && it.rowId == null) it.copy(rowId = nextRowId++) else it },
    createdAt = createdAt,
    updatedAt = updatedAt,
  )
}

/** テスト用の、場所の確保が寄せ先を探す読み出し（[FakePlaceRepository] の今の姿を見る）。 */
class FakePlaceAllocationQueries(private val places: FakePlaceRepository) : PlaceAllocationQueries {

  override suspend fun firstPlaceWithin(center: Coordinate, radiusMeters: Double): PlaceId? = places.all
    .filter { Geo.distanceMeters(it.anchor.latitude, it.anchor.longitude, center.latitude, center.longitude) <= radiusMeters }
    .minByOrNull { it.id.value }?.id

  override suspend fun placeHolding(googlePlaceId: String): PlaceId? = places.all.firstOrNull { it.facility?.googlePlaceId == googlePlaceId }?.id
}

/** テスト用の場所の確保（メモリの場所で寄せ先を探す）。 */
fun testPlaceAllocation(places: FakePlaceRepository, clock: Clock): PlaceAllocation = PlaceAllocation(places, FakePlaceAllocationQueries(places), clock)

/** テスト用の立ち寄りの事実（場所 → 立ち寄り）。 */
class FakePlaceStopsQueries : PlaceStopsQueries {
  val stops = mutableMapOf<PlaceId, PlaceStops>()

  override suspend fun stopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops> = placeIds.associateWith { stops[it] ?: PlaceStops.NONE }

  override suspend fun tracksWithStopsAt(placeId: PlaceId): List<TrackId> = emptyList()
}

/** テスト用の場所（名前・メモ・行きたいなどは引数で）。 */
fun testPlace(
  id: Long = 1L,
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
