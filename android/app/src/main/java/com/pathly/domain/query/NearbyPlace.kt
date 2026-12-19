package com.pathly.domain.query

import kotlin.uuid.Uuid

/**
 * 座標で寄せるときの寄せ先の候補（[PlaceAllocationQueries.loadPlacesWithin]）。「今ここを立ち寄り」のシートで、
 * 黙って寄せずに選べるように並べる（→ docs/specs/stops.md の「今ここを立ち寄り」）。
 *
 * @param name 表示名（自分で付けた名前・施設名・住所の順）。無ければ null。
 * @param distanceMeters 探した地点からアンカーまでの距離。
 */
data class NearbyPlace(
  val placeId: Uuid,
  val name: String?,
  val distanceMeters: Double,
)
