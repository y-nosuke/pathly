package com.pathly.domain.query

import com.pathly.domain.place.PlaceStops
import com.pathly.domain.shared.PlaceId

/**
 * 場所の集約が判断に使う、経路の側の事実の読み出し（実装は data）。アプリケーションサービスとポリシーが読んで、
 * 集約のメソッドに引数で渡す（集約はクエリを持たない → adr/0068）。
 *
 * Unit of Work の中で呼ぶと、同じトランザクションの中の今の姿を読む。
 */
interface PlaceStopsQueries {

  /** [placeIds] の場所それぞれの立ち寄りの事実。立ち寄りの無い場所は [PlaceStops.NONE]。 */
  suspend fun stopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops>

  /** [placeId] の場所の立ち寄りの事実。 */
  suspend fun stopsOf(placeId: PlaceId): PlaceStops = stopsOf(listOf(placeId))[placeId] ?: PlaceStops.NONE

  /**
   * 行きたいの見直しで変わりうる場所（いま行きたいがある場所と、立ち寄りで終わった履歴がある場所）。
   * どの場所の立ち寄りが変わったか分からない呼び出し口（場所をまとめる `reconcileWishes()` のつなぎ。#367 で消える）が使う。
   */
  suspend fun placesToReconcileWishes(): List<PlaceId>
}
