package com.pathly.domain.place

import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.StopId
import java.time.Instant
import kotlin.uuid.Uuid

// 場所の集約（[Place]）の中に持つ値とエンティティ。テーブルとの対応は docs/designs/domain-model.md の「場所」。

/**
 * いまの行きたい（`wishlist` の 1 行）。1 つの場所に最大 1 件（→ docs/specs/places.md の「行きたい」）。
 *
 * @property rowId 行の id（入れたときに振る → adr/0077）。画面は「いま行きたいか」をこの id で持つ。
 * @property wishedAt 行きたいに入れた日時。これより後の立ち寄りで「行った」になる（→ adr/0036）。
 */
data class Wish(
  val rowId: Uuid,
  val priority: Priority,
  val wishedAt: Instant,
  val updatedAt: Instant,
)

/**
 * 行きたいの履歴の 1 回（`wishlist_fulfillments` の 1 行。→ adr/0036・0064・0065）。
 *
 * @property rowId 行の id（入れたときに振る）。
 * @property priority 行きたいだったときの優先度。
 * @property wishedAt その回に行きたいに入れた日時。
 * @property fulfilledAt 行った日時（立ち寄り・選んだ立ち寄りの到着、記録なしで選んだ日）。記録なしで日付が分からないときは null。
 * @property stopId その回を終わらせた立ち寄り（[WishFulfillmentSource.STOP]・[WishFulfillmentSource.CHOSEN_STOP] の回）。記録なしで行った回と、立ち寄りが消えた回は null。
 */
data class WishFulfillment(
  val rowId: Uuid,
  val priority: Priority,
  val wishedAt: Instant,
  val fulfilledAt: Instant?,
  val source: WishFulfillmentSource,
  val stopId: StopId?,
)

/**
 * いちばん後に行きたいに入れた回（行きたいは場所に 1 つきりなので、これがいちばん新しい回）。
 * 履歴から行きたいに戻せるのはこの回だけ（→ [Place.undoFulfillment]。画面の [com.pathly.domain.query.undoableEntry] と同じ決まり）。
 */
fun List<WishFulfillment>.lastWished(): WishFulfillment? = maxWithOrNull(compareBy<WishFulfillment> { it.wishedAt }.thenBy { it.rowId.toString() })

/**
 * 施設の紐付け（`google_places` の 1 行）。Google の place ID・施設名・住所・業種・施設の座標の組。
 *
 * @property googlePlaceId Places API が返した ID だけ。地図のアイコンの ID は [MapPoi] に持つ（→ adr/0083）。
 * @property coordinate 施設の代表点。表示にだけ使い、場所のアンカーは動かさない（→ adr/0023）。取れなければ null。
 */
data class FacilityLink(
  val googlePlaceId: String,
  val name: String?,
  val address: String? = null,
  val category: PlaceCategory? = null,
  val coordinate: Coordinate? = null,
)

/** 検索・候補で選んだ施設を、施設の紐付けにする（座標は施設の代表点。表示用）。 */
fun PlaceSearchResult.toFacilityLink(): FacilityLink = FacilityLink(
  googlePlaceId = googlePlaceId,
  name = name,
  address = address,
  category = category,
  coordinate = Coordinate(latitude, longitude),
)

/**
 * 施設の解決の状態（`place_resolutions` の 1 行。→ adr/0037）。
 *
 * @property sameFacilityGooglePlaceId 分かった施設を、ほかの場所がもう持っていたときの、その施設の place ID（確認待ち）。
 * @property keptSeparate 同じ施設の相手がいても、施設情報なしで別の場所として残すと決めた。
 */
data class FacilityResolution(
  val resolvedAt: Instant,
  val sameFacilityGooglePlaceId: String? = null,
  val keptSeparate: Boolean = false,
)

/** 場所の 1 回の立ち寄り（場所の集約が判断に使う、経路の側の事実）。 */
data class StopFact(val stopId: StopId, val arrival: Instant)

/**
 * ある場所の立ち寄りの事実（立ち寄りの id と到着時刻の一覧）。集約は経路を知らないので、アプリケーションサービスかポリシーが
 * 読んで渡す（→ adr/0068 の「集約の外の事実を判断に使うときは、引数で渡す」）。
 */
data class PlaceStops(val stops: List<StopFact>) {
  /** 立ち寄りがあるか（あれば、それ自体で訪問済み。手動の訪問済みの印は付け外ししない → adr/0020）。 */
  val any: Boolean get() = stops.isNotEmpty()

  companion object {
    val NONE = PlaceStops(emptyList())
  }
}
