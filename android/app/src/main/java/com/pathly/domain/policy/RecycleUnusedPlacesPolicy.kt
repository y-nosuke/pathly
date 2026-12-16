package com.pathly.domain.policy

import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.StopsChanged
import com.pathly.domain.track.TrackDeleted
import com.pathly.util.Logger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄りが変わった（[StopsChanged]）・経路を消した（[TrackDeleted]）ら、変わった場所のうち、どこからも使われなくなった自動の場所を回収する
 * （→ docs/specs/places.md の「消す」・docs/designs/domain-model.md の「ポリシー」）。
 *
 * 判断は場所の集約（[com.pathly.domain.place.Place.recycleIfUnused]）が持ち、ここは立ち寄りの事実と計画に入っているかを読んで渡すだけ。
 * 回収した場所は `PlaceDeleted` を出すが、立ち寄りも計画の行も無い場所なので、計画のポリシーは何もしないで止まる（輪にならない）。
 *
 * 行きたいの見直し（[ReconcileWishesPolicy]）との順番に頼らない: 見直しは、行きたいか履歴のある場所の「行きたいか履歴がある」を変えない
 * （履歴を消すときは行きたいに戻すか、後の回が残る）ので、どちらが先に動いても回収するかどうかは同じになる。
 */
@Singleton
class RecycleUnusedPlacesPolicy @Inject constructor(
  private val places: PlaceRepository,
  private val stops: PlaceStopsQueries,
  private val plans: PlanLinkQueries,
  private val recordings: RecordingQueries,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopsChanged || event is TrackDeleted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    when (event) {
      is StopsChanged -> recycle(event.placeIds, scope)

      // 経路の行を消すのはポリシーの後なので、DB にはまだ消える立ち寄りが残っている。事実から外して判断する。
      is TrackDeleted -> recycle(event.placeIds, scope, excludingStops = event.stopIds)
    }
  }

  private suspend fun recycle(placeIds: Collection<PlaceId>, scope: UnitOfWorkScope, excludingStops: Set<StopId> = emptySet()) {
    if (placeIds.isEmpty()) return
    val loaded = scope.loadAll(places, placeIds)
    if (loaded.isEmpty()) return
    val ids = loaded.map { it.id }
    val facts = stops.loadStopsOf(ids)
    val inPlans = plans.loadPlacesInPlans(ids)
    // 記録中の滞在が使っている場所は、まだ立ち寄りの行が無くても使われている（消すと外部キーの違反になる）。
    val held = recordings.loadHeldPlaces(ids)
    var recycled = 0
    for (place in loaded) {
      val placeStops = (facts[place.id] ?: PlaceStops.NONE).let { f ->
        if (excludingStops.isEmpty()) f else PlaceStops(f.stops.filter { it.stopId !in excludingStops })
      }
      if (place.id in held) continue
      if (place.recycleIfUnused(placeStops, inPlan = place.id in inPlans)) {
        scope.delete(places, place)
        recycled++
      }
    }
    if (recycled > 0) logger.i("Recycled $recycled unused detected places")
  }

  private companion object {
    val logger = Logger("RecycleUnusedPlacesPolicy")
  }
}
