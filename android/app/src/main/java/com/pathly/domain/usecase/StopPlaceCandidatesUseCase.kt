package com.pathly.domain.usecase

import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.loadHiddenNearby
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GeoBounds
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄りの場所を選ぶシート（「今ここを立ち寄り」・「場所を選び直す」）に並べる登録済みの場所を引く（→ docs/specs/stops.md の「場所を選ぶシート」）。
 * 距離はいつも立ち寄りの地点（[origin]。今ここなら押した地点、選び直しなら今の場所）から測る。「本当はここにいたか」を見るための数字なので。
 */
@Singleton
class StopPlaceCandidatesUseCase @Inject constructor(
  private val allocationQueries: PlaceAllocationQueries,
  private val placeQueries: PlaceQueries,
  private val facilities: PickedFacilityResolver,
) {

  /**
   * 開いたときに並べる、[origin] から 30m 以内の場所。座標で寄せるときと同じ半径・同じ順（先に作った順）で、先頭が今までなら黙って寄せていた先
   * （「今ここ」はこれを既定に選ぶ）。
   */
  suspend fun nearby(origin: Coordinate): List<NearbyPlace> = allocationQueries.loadPlacesWithin(origin, PlaceAllocation.SAME_PLACE_RADIUS_METERS)

  /**
   * 「このエリアで探す」: 地図に映っている範囲 [area] の場所のうち、地図の中心 [center] に近いものを [AREA_LIMIT] 件まで。
   * 並びは [origin] から近い順（距離も [origin] から）。
   */
  suspend fun inArea(area: GeoBounds, center: Coordinate, origin: Coordinate): List<NearbyPlace> = allocationQueries.loadPlacesInArea(area, origin)
    .sortedBy { Geo.distanceMeters(it.latitude, it.longitude, center.latitude, center.longitude) }
    .take(AREA_LIMIT)
    .sortedBy { it.distanceMeters }

  /** 地図の施設を押したとき: その施設を紐付けている場所（あればそれを選ぶ。同じ施設を 2 つの行に分けない）。 */
  suspend fun holding(facility: PickedFacility, origin: Coordinate): NearbyPlace? = facilities.findHolder(facility)?.let { allocationQueries.loadNearbyPlace(it, origin) }

  /**
   * 地図の空き地点を押したとき: その近く（検出半径）にある、地図に見えていない場所（[isShownOnMap] が false）のうち近いもの。
   * あれば紐付けるか新しい場所にするかを聞く（「地図で指して足す」の近接確認と同じ → docs/specs/map.md の「基本の考え方」）。
   */
  suspend fun hiddenNear(point: Coordinate, isShownOnMap: (RegisteredPlace) -> Boolean): RegisteredPlace? = placeQueries.loadHiddenNearby(point.latitude, point.longitude, facility = null, isShownOnMap)

  companion object {
    /** 「このエリアで探す」で並べる登録済みの場所の上限（シートの一覧が長くなりすぎないように）。 */
    const val AREA_LIMIT = 20
  }
}
