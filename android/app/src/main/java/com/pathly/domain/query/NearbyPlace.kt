package com.pathly.domain.query

import kotlin.uuid.Uuid

/**
 * 立ち寄りの場所を選ぶシートに並べる登録済みの場所（[PlaceAllocationQueries.loadPlacesWithin]・[PlaceAllocationQueries.loadPlacesInArea]）。
 * 黙って寄せずに選べるように並べる（→ docs/specs/stops.md の「場所を選ぶシート」）。
 *
 * @param name 表示名（自分で付けた名前・施設名・住所の順）。無ければ null。
 * @param latitude アンカー（地図に選んだ場所の印を出す）。
 * @param googlePlaceId 紐付いた施設。同じ施設を「近くの施設」に重ねて出さないのに使う。
 * @param distanceMeters 測った地点（立ち寄りの地点）からアンカーまでの距離。
 */
data class NearbyPlace(
  val placeId: Uuid,
  val name: String?,
  val latitude: Double,
  val longitude: Double,
  val distanceMeters: Double,
  val googlePlaceId: String? = null,
)
