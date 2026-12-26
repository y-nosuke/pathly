package com.pathly.domain.place

/**
 * 画面で選んだ施設（登録・立ち寄りの追加・場所の選び直し）。**どこから選んだかで ID の意味が違う**ので、型で分ける（→ adr/0083）。
 * 地図のアイコンの ID は、同じ施設でも Places API の ID と違うことが多い。混ぜて照合・保存すると、登録済みの施設が見つからない。
 */
sealed interface PickedFacility {
  /** Google に問い合わせる・Google マップで開くときの ID（どちらの ID でも通じる）。照合・保存には使わない。 */
  val lookupId: String
  val name: String?

  /** 検索・近くの施設の候補から選んだ施設。[googlePlaceId] は Places API が返した ID。 */
  data class Confirmed(val googlePlaceId: String, override val name: String?) : PickedFacility {
    override val lookupId: String get() = googlePlaceId
  }

  /** 地図の施設のアイコンを押した。[mapPoiId] は地図の SDK が返した ID。 */
  data class OnMap(val mapPoiId: String, override val name: String?) : PickedFacility {
    override val lookupId: String get() = mapPoiId
  }
}

/** 検索・候補の結果を、選んだ施設にする。 */
fun PlaceSearchResult.toPickedFacility(): PickedFacility.Confirmed = PickedFacility.Confirmed(googlePlaceId, name)

/**
 * 地図の施設のアイコンの ID（`google_map_pois` の 1 行 → adr/0083）。
 *
 * @property name アイコンに出ていた施設名。API で確かめるまでの表示に使う。
 */
data class MapPoi(val id: String, val name: String?)

/**
 * 場所の確保（[PlaceAllocation.forUser]）に渡す施設。[link] は API で確かめた施設（確かめられなかったら null）、[mapPoi] は押したアイコン。
 */
data class FacilityToLink(val link: FacilityLink?, val mapPoi: MapPoi? = null)

/** 問い合わせずに分かる範囲だけの [FacilityToLink]。アイコンなら、確かめるのは後になる（[Place.awaitsFacility]）。 */
fun PickedFacility.withoutLookup(): FacilityToLink = when (this) {
  is PickedFacility.Confirmed -> FacilityToLink(FacilityLink(googlePlaceId, name))
  is PickedFacility.OnMap -> FacilityToLink(link = null, mapPoi = MapPoi(mapPoiId, name))
}
