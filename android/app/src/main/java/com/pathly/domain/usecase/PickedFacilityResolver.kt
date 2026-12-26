package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.FacilityToLink
import com.pathly.domain.place.MapPoi
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.toFacilityLink
import com.pathly.domain.place.withoutLookup
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWork
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 画面で選んだ施設（[PickedFacility]）を、登録済みの場所・API で確かめた施設に引き当てる（→ adr/0083）。登録・立ち寄りの追加・
 * 場所の選び直しが、同じ決まりで使う。
 *
 * 地図のアイコンは、まずアイコンの ID で探し（端末の中だけ）、無ければ API に問い合わせて、返った ID で探す。
 * **通信するので Unit of Work の外で呼ぶ**。通信できなければ、分かる範囲（未登録の扱い・アイコンの ID だけ）を返す。
 */
@Singleton
class PickedFacilityResolver @Inject constructor(
  private val placeSearch: PlaceSearch,
  private val holders: PlaceAllocationQueries,
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
) {

  /** [facility] を持つ登録済みの場所。無ければ null。問い合わせて見つけた場所には、アイコンの ID を覚えさせる（次は問い合わせない）。 */
  suspend fun findHolder(facility: PickedFacility): PlaceId? = when (facility) {
    is PickedFacility.Confirmed -> holders.loadPlaceKnownBy(facility.googlePlaceId)

    is PickedFacility.OnMap ->
      holders.loadPlaceKnownBy(facility.mapPoiId)
        ?: placeSearch.fetch(facility.mapPoiId)
          ?.let { holders.loadPlaceKnownBy(it.googlePlaceId) }
          ?.also { remember(it, MapPoi(facility.mapPoiId, facility.name)) }
  }

  /** 場所の確保に渡す形にする。アイコンで選んだ施設は、登録済みと分かっていなければ API で確かめる。 */
  suspend fun resolve(facility: PickedFacility): FacilityToLink {
    val known = facility.withoutLookup()
    if (facility !is PickedFacility.OnMap || holders.loadPlaceKnownBy(facility.mapPoiId) != null) return known
    return known.copy(link = placeSearch.fetch(facility.mapPoiId)?.toFacilityLink())
  }

  private suspend fun remember(placeId: PlaceId, poi: MapPoi) {
    unitOfWork.run {
      if (holders.loadPlaceHoldingMapPoi(poi.id) != null) return@run
      // 押しただけで、直前の削除・まとめるの「取り消す」を効かなくしない（覚えるのは、次に押したときでよい）。
      if (isKeptForUndo(places, placeId)) return@run
      val place = load(places, placeId) ?: return@run
      if (place.rememberMapPoi(poi)) save(places, place)
    }
  }
}
