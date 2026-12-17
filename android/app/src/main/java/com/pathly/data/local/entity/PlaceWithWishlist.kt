package com.pathly.data.local.entity

import com.pathly.domain.place.PlaceCategory
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 「場所」タブの一覧1行。places に google_places（あれば）・wishlist（あれば）・
 * visited_places（あれば）・立ち寄り件数を LEFT JOIN した射影。
 *
 * `@Relation` ではなく明示的な JOIN クエリの結果にすることで、Room が places / google_places /
 * wishlist / visited_places / stops すべてのテーブルを購読し、命名・行きたいの付け外し・
 * 訪問済みの付け外し・立ち寄り検出に即座に追従する。
 */
data class PlaceWithWishlist(
  val id: Uuid,
  // places（ユーザー入力）
  val name: String?,
  val latitude: Double,
  val longitude: Double,
  val note: String?,
  val createdAt: Date,
  val updatedAt: Date,
  // google_places（未解決なら null）
  val googlePlaceId: String?,
  val googleName: String?,
  val googleAddress: String?,
  // 業種はマスタ（google_place_categories）から結合して持つ。code が無ければ業種なし。
  val categoryCode: String?,
  val categoryDisplayName: String?,
  // wishlist（未登録なら null）
  val wishlistId: Uuid?,
  val priority: Int?,
  // visited_places（手動で訪問済みにしていなければ null）。行きたいとは独立。
  val markedVisitedAt: Date?,
  // この場所への立ち寄り（訪問）件数。>0 なら実際に訪れている。
  val visitCount: Int,
  // 直近の立ち寄り（arrivalTime の最大）。立ち寄りが無ければ null。訪問順の並べ替えに使う。
  val lastStopAt: Date?,
  // 行きたいの履歴（wishlist_fulfillments）の件数＝行きたいで行った回数と、最後に行った日時（→ adr/0036）。
  val fulfilledWishCount: Int = 0,
  val lastFulfilledAt: Date? = null,
  // 同じ施設の相手がいて、まだ決めていないときの相手の id と表示名（→ adr/0037）。
  val sameFacilityPlaceId: Uuid? = null,
  val sameFacilityName: String? = null,
  // 地域（places の列。まだ引いていない・分からなければ null。→ adr/0029）。
  val regionCountryCode: String? = null,
  val regionPrefecture: String? = null,
  val regionCity: String? = null,
  // この場所を使っている計画の数（→ adr/0050）。
  val planCount: Int = 0,
) {
  val category: PlaceCategory? get() = categoryCode?.let { PlaceCategory(it, categoryDisplayName) }
}
