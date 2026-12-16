package com.pathly.domain.query

import com.pathly.domain.place.PlaceStops
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId

/**
 * 場所の集約が判断に使う、経路の側の事実の読み出し（実装は data）。アプリケーションサービスとポリシーが読んで、
 * 集約のメソッドに引数で渡す（集約はクエリを持たない → adr/0068）。
 *
 * Unit of Work の中で呼ぶと、同じトランザクションの中の今の姿を読む。
 */
interface PlaceStopsQueries {

  /** [placeIds] の場所それぞれの立ち寄りの事実。立ち寄りの無い場所は [PlaceStops.NONE]。 */
  suspend fun loadStopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops>

  /** [placeId] の場所の立ち寄りの事実。 */
  suspend fun loadStopsOf(placeId: PlaceId): PlaceStops = loadStopsOf(listOf(placeId))[placeId] ?: PlaceStops.NONE

  /** [placeId] の場所の立ち寄りがある経路（場所をまとめたとき、立ち寄りを付け替える経路を引く）。 */
  suspend fun loadTracksWithStopsAt(placeId: PlaceId): List<TrackId>
}
