package com.pathly.domain.query

import java.util.Date
import kotlin.uuid.Uuid

/**
 * ある場所への訪問1件。「場所→関連経路の一覧」の1行。
 * その場所に立ち寄ったお出掛け（[trackId]）と、その場所での滞在時刻を持つ。
 */
data class PlaceVisit(
  /** その訪問の立ち寄り。 */
  val stopId: Uuid,
  val trackId: Uuid,
  /** お出掛け（経路）の開始日時＝一覧に出す「日付」。 */
  val outingDate: Date,
  /** お出掛け（経路）の名前。付けていなければ null。 */
  val trackName: String? = null,
  val arrivalTime: Date,
  val departureTime: Date,
  /** その訪問（stop）のメモ。null/空=メモ無し。場所詳細では表示のみ（編集は履歴詳細）。 */
  val note: String? = null,
) {
  /** その場所での滞在時間（分・切り捨て）。 */
  val stayMinutes: Int get() = ((departureTime.time - arrivalTime.time) / 1000 / 60).toInt()
}
