package com.pathly.domain.policy

import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.recording.StayPlaceAssigned
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.StopsChanged
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所が立ち寄りに使われたら、名前をまだ引いていなければ後で引くよう積む（[ResolvePlaceName] → アウトボックス・adr/0074）。
 *
 * - 立ち寄りが変わった（[StopsChanged]）: そのうち立ち寄りが残っている場所（付け替えた前の場所・消した立ち寄りの場所は、立ち寄りが無ければ積まない）。
 * - 立ち寄り中の場所が決まった（[StayPlaceAssigned]）: その場所。
 *
 * 場所を作っただけでは積まない（行きたいに座標だけで登録した場所は、立ち寄るまで引かない → adr/0014 の費用の方針）。
 * 解決の記録がある場所（引いた・自分で名前や施設を決めた）は積まない。
 */
@Singleton
class RequestPlaceNamePolicy @Inject constructor(
  private val places: PlaceRepository,
  private val stops: PlaceStopsQueries,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopsChanged || event is StayPlaceAssigned

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val candidates: Collection<PlaceId> = when (event) {
      is StopsChanged -> stops.loadStopsOf(event.placeIds).filterValues { it.any }.keys
      is StayPlaceAssigned -> listOf(event.placeId)
      else -> return
    }
    for (place in scope.loadAll(places, candidates)) {
      if (place.resolution == null) scope.defer(ResolvePlaceName(place.id))
    }
  }
}
