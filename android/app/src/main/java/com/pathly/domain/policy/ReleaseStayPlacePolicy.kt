package com.pathly.domain.policy

import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.recording.StayPlaceReleased
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄り中のために持っていた場所を使わなくなった（[StayPlaceReleased]）ら、どこからも使われていなければ消す。
 *
 * 判断は場所の集約: その立ち寄り中のために作った場所なら [com.pathly.domain.place.Place.discardIfUnused]（自分で作った場所でも消す）、
 * そうでなければ [com.pathly.domain.place.Place.recycleIfUnused]（検出が作った場所だけ）。ここは事実を集めて渡すだけ。
 * 記録中の集約は先に保存されているので、[RecordingQueries.loadHeldPlaces] は手放した後の姿を読む。
 */
@Singleton
class ReleaseStayPlacePolicy @Inject constructor(
  private val places: PlaceRepository,
  private val stops: PlaceStopsQueries,
  private val plans: PlanLinkQueries,
  private val recordings: RecordingQueries,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StayPlaceReleased

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val released = event as StayPlaceReleased
    val place = scope.load(places, released.placeId) ?: return
    if (recordings.loadHeldPlaces(listOf(place.id)).isNotEmpty()) return
    val placeStops = stops.loadStopsOf(place.id)
    val inPlan = place.id in plans.loadPlacesInPlans(listOf(place.id))
    val remove = if (released.createdForStay) place.discardIfUnused(placeStops, inPlan) else place.recycleIfUnused(placeStops, inPlan)
    if (remove) scope.delete(places, place)
  }
}
