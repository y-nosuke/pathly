package com.pathly.domain.query

import com.pathly.domain.place.WishFulfillmentSource
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 行きたいで行った 1 回（行きたいの履歴の 1 行 → adr/0036・adr/0065）。場所の編集の「行きたいで N 回行った」から開く一覧に出す。
 *
 * @property fulfilledAt 行った日時。記録なしで行った日が分からなければ null。
 * @property stopId 終わらせた立ち寄り（選んで結び付けた立ち寄りも）。記録なしで行った回は null。
 * @property trackId 終わらせた立ち寄りのお出掛け（経路）。記録なしで行った回は null。
 * @property trackName その経路の名前（付けていなければ null）。
 * @property trackStartTime その経路の開始日時。
 */
data class WishHistoryEntry(
  val id: Uuid,
  val source: WishFulfillmentSource,
  val fulfilledAt: Date?,
  val trackId: Uuid?,
  val trackName: String?,
  val trackStartTime: Date?,
  val stopId: Uuid? = null,
)
