package com.pathly.domain.query

import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.PlaceId

/**
 * 場所の確保（`com.pathly.domain.place.PlaceAllocation`）が寄せ先を探す読み出し（実装は data）。どちらも 1 回の問い合わせで引き、
 * 場所の数で読み込みの回数が増えない。Unit of Work の中で呼ぶと、同じトランザクションの中の今の姿（その中で作った場所も）を読む。
 */
interface PlaceAllocationQueries {

  /** [center] から [radiusMeters] 以内にある場所のうち、いちばん近いもの（同じ距離なら古いもの）。無ければ null。距離はアンカーで測る（→ adr/0023・0097）。 */
  suspend fun loadNearestPlaceWithin(center: Coordinate, radiusMeters: Double): PlaceId?

  /**
   * [center] から [radiusMeters] 以内にある場所を、[loadNearestPlaceWithin] と同じ順（近い順。同じ距離なら作った順）で全部。
   * 先頭が [loadNearestPlaceWithin] の返すもの。距離はアンカーで測る（→ adr/0023）。
   */
  suspend fun loadPlacesWithin(center: Coordinate, radiusMeters: Double): List<NearbyPlace>

  /**
   * [area] の中にある場所（立ち寄りの場所を選ぶシートの「このエリアで探す」）。距離は [from] から測る。並びは決めない。
   */
  suspend fun loadPlacesInArea(area: GeoBounds, from: Coordinate): List<NearbyPlace>

  /** [placeId] の場所を、[from] からの距離を添えて（地図の施設を押したときに登録済みの場所を選ぶ）。無ければ null。 */
  suspend fun loadNearbyPlace(placeId: PlaceId, from: Coordinate): NearbyPlace?

  /** [googlePlaceId] の施設を紐付けている場所（施設は 1 つの場所にしか付かない → adr/0025）。無ければ null。 */
  suspend fun loadPlaceHolding(googlePlaceId: String): PlaceId?

  /** 地図のアイコン [mapPoiId] が指す場所（一度押して覚えたもの → adr/0083）。無ければ null。 */
  suspend fun loadPlaceHoldingMapPoi(mapPoiId: String): PlaceId?

  /**
   * [id] の施設の場所（選んだ施設の寄せ先を探すとき）。確かめた施設の ID とアイコンの ID のどちらで持っていても見つける。性質は違うが、
   * どちらも Google の施設の ID なので、同じ文字列なら同じ施設（アイコンの ID が API の ID と同じ施設・v33 で移した行がある → adr/0083）。
   */
  suspend fun loadPlaceKnownBy(id: String): PlaceId? = loadPlaceHolding(id) ?: loadPlaceHoldingMapPoi(id)
}
