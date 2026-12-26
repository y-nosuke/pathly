package com.pathly.domain.gateway

import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.shared.Coordinate

/**
 * 座標から最寄りの施設を引く（ネットワーク。実装は data の Places）。**Unit of Work の中では呼ばない**。
 */
interface PlaceNameLookup {

  suspend fun lookup(at: Coordinate): Result

  /** 地図のアイコン [mapPoiId] の施設を引く（座標の最寄りではなく、選んだ施設そのもの → adr/0083）。 */
  suspend fun lookupMapPoi(mapPoiId: String): Result

  sealed interface Result {
    /** 施設が見つかった。 */
    data class Found(val facility: FacilityLink) : Result

    /** 問い合わせたが施設が無かった（以後、自動では引かない → adr/0014）。 */
    data object NoMatch : Result

    /** 問い合わせなかった（オフライン・失敗）。何も記録せず、後でまた引く。 */
    data object NotAttempted : Result
  }
}

/**
 * 座標から地域を引く（端末の Geocoder。ネットワークを使うことがある。実装は data）。**Unit of Work の中では呼ばない**。
 */
interface PlaceRegionLookup {

  suspend fun lookup(at: Coordinate): Result

  sealed interface Result {
    /** 引けた（住所が無い海の上などは分からない地域 → [PlaceRegion.UNKNOWN]）。 */
    data class Found(val region: PlaceRegion) : Result

    /** 引けなかった（通信の失敗など）。後でまた引く。 */
    data object Failed : Result

    /** この端末では引けない（Geocoder が無い）。 */
    data object Unavailable : Result
  }
}
