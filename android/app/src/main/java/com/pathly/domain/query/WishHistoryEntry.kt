package com.pathly.domain.query

import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 行きたいで行った 1 回（行きたいの履歴の 1 行 → adr/0036・adr/0065）。場所の編集の「行きたいで N 回行った」から開く一覧に出す。
 *
 * @property wishedAt その回に行きたいに入れた日時。
 * @property priority 行きたいだったときの優先度（行きたいに戻すと、この優先度で戻る）。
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
  val wishedAt: Date,
  val priority: Priority,
)

/**
 * 履歴から行きたいに戻せる回（無ければ null）。いちばん後に入れた回で、手で終えた回のときだけ
 * （→ adr/0081。決まりは [com.pathly.domain.place.Place.undoFulfillment] と同じ）。いま行きたいなら戻せないので、呼び出し側で見る。
 */
fun List<WishHistoryEntry>.undoableEntry(): WishHistoryEntry? = maxWithOrNull(compareBy<WishHistoryEntry> { it.wishedAt }.thenBy { it.id.toString() })
  ?.takeIf { it.source.byHand }
