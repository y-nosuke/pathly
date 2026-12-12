package com.pathly.domain.usecase

import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.Place
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanHistoryWriter
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.policy.PlanItemsOfPlacePolicy
import com.pathly.domain.policy.Policy
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.policy.RepointMergedPlaceStopsPolicy
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.at
import java.time.Clock
import java.time.ZoneOffset

/**
 * 場所をまとめる・消す手順のテストの組み立て。集約の Repository はメモリの偽物で、ポリシーは本番と同じものを全部つなぐ。
 * 場所を消すと、本物の外部キー（確認を遅らせた NO ACTION）の代わりに、立ち寄り・計画の行が残っていれば落ちる。
 *
 * @param order ポリシーの並び（順番に頼らないことを確かめるときに逆にする）。
 * @param without 外すポリシー（付け替え漏れが外部キーの違反になることを確かめる）。
 */
class PlaceMergeDeleteFixture(
  order: (List<Policy>) -> List<Policy> = { it },
  without: Set<Class<out Policy>> = emptySet(),
) {
  val tracks = FakeTrackRepository()
  val places = FakePlaceRepository()
  val plans = FakePlanRepository()
  val planQueries = FakePlanLinkQueries(plans, FakePlanDraftRepository())
  val history = FakePlanHistoryWriter(plans)
  val liveStops = FakeLiveStopPlaces()
  val clock: Clock = Clock.fixed(at(1000), ZoneOffset.UTC)
  private val stops = TrackBackedPlaceStopsQueries(tracks)

  private val policies: List<Policy> = listOf(
    ReconcileWishesPolicy(places, stops, clock),
    RepointMergedPlaceStopsPolicy(tracks, stops),
    PlanItemsOfPlacePolicy(plans, planQueries, clock),
    RecycleUnusedPlacesPolicy(places, stops, planQueries, liveStops),
    PlanHistoryProjection(history),
  ).filter { it::class.java !in without }

  val unitOfWork = testUnitOfWork(*order(policies).toTypedArray())
  val merge = MergePlacesUseCase(unitOfWork, places, planQueries, liveStops, clock)
  val delete = DeletePlaceUseCase(unitOfWork, places, stops, liveStops)

  init {
    places.onDelete = { id ->
      check(tracks.allStops().none { it.placeId == id }) { "立ち寄りが場所 ${id.value} を指したまま（外部キー）" }
      check(plans.all.none { p -> p.content.items.any { it.placeId == id } }) { "計画の行が場所 ${id.value} を指したまま（外部キー）" }
    }
  }

  /** 場所・経路・計画・版の今の姿（取り消しで戻ったか・順番で変わらないかを比べる）。 */
  fun snapshot(): String = buildString {
    for (id in 1L..99L) places[id]?.let { appendLine(it.describe()) }
    for (id in 1L..9L) tracks[id]?.let { t -> appendLine("track $id: ${t.stops.map { "${it.id?.value}@${it.placeId.value}" }}") }
    for (p in plans.all) appendLine("plan ${p.id?.value}: ${p.content.items.map { "${it.id}@${it.placeId?.value}" }} ${p.updatedAt}")
    for (v in history.versions) appendLine("version ${v.planId.value} ${v.reason} ${v.content.items.map { it.placeId?.value }}")
  }

  private fun Place.describe(): String = "place ${id.value}: $source name=${name?.value} note=${note?.value} wish=${wish?.let { "${it.priority}/${it.wishedAt}" }} " +
    "visited=$visitedMarkedAt rounds=${fulfillments.map { "${it.stopId?.value}/${it.fulfilledAt}" }} facility=${facility?.googlePlaceId}"

  /** 記録中の滞在が覚えている場所の偽物（[repoint] は [live] の経路を差し替える）。 */
  class FakeLiveStopPlaces : LiveStopPlaces {
    val live = mutableMapOf<TrackId, PlaceId>()

    override fun repoint(from: PlaceId, into: PlaceId): Set<TrackId> {
      val replaced = live.filterValues { it == from }.keys
      replaced.forEach { live[it] = into }
      return replaced.toSet()
    }

    override fun restore(trackIds: Set<TrackId>, from: PlaceId, into: PlaceId) {
      trackIds.filter { live[it] == into }.forEach { live[it] = from }
    }

    override fun holds(placeId: PlaceId): Boolean = placeId in live.values
  }
}
