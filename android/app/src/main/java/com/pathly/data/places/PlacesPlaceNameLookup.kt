package com.pathly.data.places

import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.shared.Coordinate
import javax.inject.Inject
import javax.inject.Singleton

/** [PlaceNameLookup] の実装（Places の最寄りの施設 → [PlacesNameResolver]）。 */
@Singleton
class PlacesPlaceNameLookup @Inject constructor(
  private val resolver: PlacesNameResolver,
) : PlaceNameLookup {

  override suspend fun lookup(at: Coordinate): PlaceNameLookup.Result = when (val outcome = resolver.resolve(at.latitude, at.longitude)) {
    is PlacesNameResolver.Outcome.Found -> PlaceNameLookup.Result.Found(
      FacilityLink(
        googlePlaceId = outcome.googlePlaceId,
        name = outcome.name,
        address = outcome.address,
        category = outcome.category,
        // 施設の代表点は表示用（場所のアンカーは動かさない → adr/0023）。
        coordinate = if (outcome.latitude != null && outcome.longitude != null) Coordinate(outcome.latitude, outcome.longitude) else null,
      ),
    )

    PlacesNameResolver.Outcome.NoMatch -> PlaceNameLookup.Result.NoMatch

    PlacesNameResolver.Outcome.NotAttempted -> PlaceNameLookup.Result.NotAttempted
  }
}
