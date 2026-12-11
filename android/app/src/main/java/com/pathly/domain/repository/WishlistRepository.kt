package com.pathly.domain.repository

import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceRegistration
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.WishFulfillment
import kotlinx.coroutines.flow.Flow

/**
 * 「場所」タブのデータを担う。全ての場所（places）を一覧し、各場所の「行きたい」登録
 * （wishlist）を付け外し・編集する。詳細は docs/designs/wishlist.md を参照。
 */
interface WishlistRepository {

  /** 全ての場所を、行きたい登録（あれば）付きでリアクティブに取得する。 */
  fun getPlaces(): Flow<List<PlaceListItem>>

  /** 単一の場所を、行きたい登録付きで一回取得する（記録画面で既存 place をその場で編集するため）。無ければ null。 */
  suspend fun getPlace(placeId: Long): PlaceListItem?

  /**
   * 単一の場所を、行きたい登録付きでリアクティブに取得する。無ければ null。
   * 編集画面（場所詳細・地図の場所シート）が保存したあとも最新値を保ち、削除されたら
   * null になって画面を閉じられるようにする。
   */
  fun observePlace(placeId: Long): Flow<PlaceListItem?>

  /** その場所を含むお出掛け（経路）の一覧。新しい順。訪問が無ければ空。 */
  fun getVisits(placeId: Long): Flow<List<PlaceVisit>>

  /** その場所の「行きたいで行った」の回ごとの一覧（新しい順・日付の分からない回は最後 → adr/0065）。 */
  fun getWishHistory(placeId: Long): Flow<List<WishFulfillment>>

  /**
   * Google の place ID から施設情報（名前・住所・カテゴリ）を取得する（POI をタップしたときの
   * 場所シートのプレビュー用）。結果は直近1件がキャッシュされ、続く登録時の取得で使い回される（二度叩かない）。
   * オフライン・失敗時は null。
   */
  suspend fun fetchPlaceDetails(googlePlaceId: String): PlaceSearchResult?

  /**
   * 場所の登録（地図タップ・検索）で、登録する場所を見つけるか作る（名前・メモ・施設・行きたいは書かない。それは場所の集約が書く）。
   * [googlePlaceId]（POI タップ・検索由来）があれば施設の同一性で、[forceNewPlace] なら必ず新しく、どちらでもなければ座標（30m）で同定する。
   * 見つけた場所がユーザーの登録でなかったら、ユーザーの登録に上げる（自動回収から守る）。ロックは取らない（Unit of Work の中から呼べる）。
   */
  suspend fun findOrCreatePlaceForRegistration(
    latitude: Double,
    longitude: Double,
    googlePlaceId: String?,
    forceNewPlace: Boolean,
  ): PlaceRegistration

  /** [googlePlaceId] の施設を持つ場所があり、施設名も分かっているか（登録で施設の詳細を引き直すかの判断に使う）。 */
  suspend fun isFacilityNamed(googlePlaceId: String): Boolean

  /**
   * 手動登録の近接確認用: 近く（検出半径 50m）の既存の場所を、近い順に全部返す（無ければ空）。
   * 地図に見えていない（表示 OFF・絞り込みで隠れた）ものが近接確認の対象になる。
   */
  suspend fun findNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace>

  /**
   * [googlePlaceId] の施設を、[exceptPlaceId] 以外の場所がもう持っていればその場所（無ければ null）。
   * 場所の編集で施設を選んだ直後に、同じ施設の場所があるかを確かめる（→ docs/specs/places.md の「同じ施設の場所が 2 つになったとき」）。
   */
  suspend fun placeHoldingFacility(googlePlaceId: String, exceptPlaceId: Long): SameFacilityPlace?

  /** 座標の近くの POI 候補を返す（場所詳細で「Googleで情報を取得」時の候補提示に使う）。 */
  suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult>
}
