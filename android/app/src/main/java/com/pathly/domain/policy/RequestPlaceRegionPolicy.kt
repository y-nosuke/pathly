package com.pathly.domain.policy

import com.pathly.domain.place.PlaceCreated
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import javax.inject.Inject
import javax.inject.Singleton

/** 場所を作ったら（[PlaceCreated]）、地域を後で引くよう積む（[ResolvePlaceRegion] → アウトボックス・adr/0029・adr/0074）。 */
@Singleton
class RequestPlaceRegionPolicy @Inject constructor() : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PlaceCreated

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    scope.defer(ResolvePlaceRegion((event as PlaceCreated).placeId))
  }
}
