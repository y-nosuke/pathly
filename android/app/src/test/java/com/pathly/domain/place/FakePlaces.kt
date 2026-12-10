package com.pathly.domain.place

import com.pathly.domain.model.PlaceSource
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWork
import java.time.Instant

/**
 * テスト用の場所の集約の Repository（メモリ）。保存した姿を写しで持ち、読むたびに新しい写しを返す（DB と同じく、読んだ集約を直しても
 * 保存するまで変わらない）。行の id の無い行きたい・履歴には、保存のときに id を振る。
 */
class FakePlaceRepository : PlaceRepository {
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

  override suspend fun load(id: PlaceId, access: UnitOfWork.Access): Place? = stored[id]?.copy()

  override fun copyOf(aggregate: Place): Place = aggregate.copy()

  override suspend fun save(aggregate: Place, current: Place?, access: UnitOfWork.Access): PlaceId {
    saveCount++
    stored[aggregate.id] = aggregate.copy(assignRowIds = true)
    return aggregate.id
  }

  override suspend fun delete(id: PlaceId, access: UnitOfWork.Access) {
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

/** テスト用の立ち寄りの事実（場所 → 立ち寄り）。 */
class FakePlaceStopsQueries : PlaceStopsQueries {
  val stops = mutableMapOf<PlaceId, PlaceStops>()

  override suspend fun stopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops> = placeIds.associateWith { stops[it] ?: PlaceStops.NONE }

  override suspend fun placesToReconcileWishes(): List<PlaceId> = stops.keys.toList()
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
): Place = Place(
  id = PlaceId(id),
  anchor = Coordinate(35.0, 139.0),
  source = PlaceSource.USER,
  name = com.pathly.domain.shared.PlaceName.of(name),
  note = null,
  region = null,
  facility = facility,
  resolution = null,
  wish = wish,
  visitedMarkedAt = visitedMarkedAt,
  fulfillments = fulfillments,
  createdAt = at,
  updatedAt = at,
)
