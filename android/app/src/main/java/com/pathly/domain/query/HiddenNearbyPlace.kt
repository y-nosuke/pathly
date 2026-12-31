package com.pathly.domain.query

import com.pathly.domain.place.PickedFacility

/**
 * 地点に場所を作る前に「紐付けるか、新しく作るか」を聞く相手（→ docs/specs/places.md の「同じ場所を二重に作らない」）。
 * 聞かなくてよければ null。場所の登録と、立ち寄りを手で足す・選び直すときで同じ判断にするため、ここだけに置く。
 *
 * - 施設（[facility] あり）は施設の同一性で同定するので聞かない
 * - 近くの場所のうち、地図に見えているもの（[isShownOnMap] が true）は、ユーザーがその目で見たうえで地点を指しているので聞かない
 * - 見えていないもの（表示 OFF、または地図の絞り込みで隠れている）があれば、最寄りのそれを返す
 */
suspend fun PlaceQueries.loadHiddenNearby(
  latitude: Double,
  longitude: Double,
  facility: PickedFacility?,
  isShownOnMap: (RegisteredPlace) -> Boolean,
): RegisteredPlace? {
  if (facility != null) return null
  return loadNearbyPlaces(latitude, longitude).firstOrNull { !isShownOnMap(it) }
}
