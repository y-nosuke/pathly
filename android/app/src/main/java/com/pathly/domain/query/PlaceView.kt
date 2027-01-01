package com.pathly.domain.query

import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceCategoryFacet
import java.util.Date
import java.util.Locale
import kotlin.uuid.Uuid

/**
 * 場所そのもの（経路とは独立）。立ち寄りで検出した場所・手動追加・行きたい場所、
 * すべてここで管理する。詳細は docs/designs/place-info-enrichment.md を参照。
 *
 * 名前は「ユーザーが付けた名前（[name]）」と「Google 由来（[googleName]）」を分けて持ち、
 * 表示は [displayName] のフォールバックで解決する（基本は Google 名、上書きがあれば自分の名前）。
 *
 * @property name 自分で付けた名前。null は未命名。
 * @property googleName Google の施設名（未解決・POIに名前無しは null）。
 * @property googleAddress Google の住所。
 * @property category Google のカテゴリ（業種）。未解決・業種なしは null。
 * @property isAutoDetected 検出が作り、まだ自分で選んでいない場所。
 */
data class PlaceView(
  val id: Uuid,
  val name: String?,
  val latitude: Double,
  val longitude: Double,
  val note: String?,
  val googleName: String?,
  val googleAddress: String?,
  val category: PlaceCategory?,
  /** Google の place ID（Google マップで施設ページを開く参照キー）。未解決は null。 */
  val googlePlaceId: String?,
  val createdAt: Date,
  val updatedAt: Date,
  val isAutoDetected: Boolean = false,
) {
  /** 名前も施設も無く、自分で選んでもいない（立ち寄りの行に「場所を選ぶ」を出す → docs/specs/stops.md の「名前が付く条件」）。 */
  val needsPlaceChoice: Boolean get() = isAutoDetected && name == null && googleName == null && googlePlaceId == null

  /** 表示名。自分の名前 → Google 名 → 住所 → 座標 の順にフォールバックする。 */
  val displayName: String
    get() = name
      ?: googleName
      ?: googleAddress
      ?: String.format(Locale.US, "%.5f, %.5f", latitude, longitude)

  /** 業種の選択肢。Google の施設情報は place ID の有無で判断する。 */
  val categoryFacet: PlaceCategoryFacet get() = PlaceCategoryFacet.of(googlePlaceId != null, category?.code)
}
