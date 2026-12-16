package com.pathly.domain.query

import com.pathly.domain.model.NamedPlace
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPending
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.WishFulfillment
import kotlinx.coroutines.flow.Flow

/**
 * 場所（places）と、その行きたい（wishlist）の読み出し（実装は data）。集約は通さない（→ docs/designs/domain-model.md の「読み出しの流れ」）。
 * 場所を書くのはアプリケーションサービス（`PlaceEditUseCase`・`MergePlacesUseCase`・`DeletePlaceUseCase` など）、
 * Places への問い合わせは `com.pathly.domain.gateway.PlaceSearch`。詳細は docs/designs/places.md・wishlist.md。
 */
interface PlaceQueries {

  /** 全ての場所を、行きたい登録（あれば）付きでリアクティブに取得する（「場所」タブ）。 */
  fun getPlaces(): Flow<List<PlaceListItem>>

  /**
   * 単一の場所を、行きたい登録付きでリアクティブに取得する。無ければ null。
   * 編集画面（場所詳細・地図の場所シート）が保存したあとも最新値を保ち、削除されたら null になって画面を閉じられるようにする。
   */
  fun observePlace(placeId: Long): Flow<PlaceListItem?>

  /** その場所を含むお出掛け（経路）の一覧。新しい順。訪問が無ければ空。 */
  fun getVisits(placeId: Long): Flow<List<PlaceVisit>>

  /** その場所の「行きたいで行った」の回ごとの一覧（新しい順・日付の分からない回は最後 → adr/0065）。 */
  fun getWishHistory(placeId: Long): Flow<List<WishFulfillment>>

  /** 地図の「登録済みの場所」表示用に、全 place（USER・DETECTED）を最小情報でリアクティブに取得する。 */
  fun observeRegisteredPlaces(): Flow<List<RegisteredPlace>>

  /** その経路の未取得（googlePlaceId 無し）の place 件数（「場所を取得」ボタン表示用）。 */
  fun unresolvedCountForTrack(trackId: Long): Flow<Int>

  /**
   * ある経路の場所のうち、同じ施設の相手がいて、まとめるか別のまま残すかをまだ決めていないもの
   * （経路詳細の「確認待ち」 → adr/0037）。決めたり相手が消えたりすると外れる。
   */
  fun observeSameFacilityPending(trackId: Long): Flow<List<SameFacilityPending>>

  /**
   * 手動追加の近接確認用: 座標の近く（検出半径 [com.pathly.domain.model.StopDetector.RADIUS_METERS]）の
   * 既存の場所を、近い順に全部返す（無ければ空）。地図に見えていない（表示 OFF・絞り込みで隠れた）ものが
   * 近接確認の対象になり、「近くに既存あり→紐付け/新規」を出す。
   */
  suspend fun findNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace>

  /**
   * 座標から [radiusMeters] 以内の既存の場所を、距離つきで近い順に返す（無ければ空）。
   * 手でまとめる相手の候補に使う（場所の編集の「ほかの場所とまとめる」）。
   */
  suspend fun findPlacesAround(latitude: Double, longitude: Double, radiusMeters: Double): List<PlaceWithDistance>

  /** [googlePlaceId] の施設を持つ場所があり、施設名も分かっているか（登録で施設の詳細を引き直すかの判断に使う）。 */
  suspend fun isFacilityNamed(googlePlaceId: String): Boolean

  /**
   * [googlePlaceId] の施設を、[exceptPlaceId] 以外の場所がもう持っていればその場所（無ければ null）。
   * 場所の編集で施設を選んだ直後に、同じ施設の場所があるかを確かめる（→ docs/specs/places.md の「同じ施設の場所が 2 つになったとき」）。
   */
  suspend fun placeHoldingFacility(googlePlaceId: String, exceptPlaceId: Long): SameFacilityPlace?

  /**
   * 座標から同じ場所とみなす距離（[com.pathly.domain.place.PlaceAllocation.SAME_PLACE_RADIUS_METERS]）の矩形に入る場所の、
   * 名前と Google の情報（再解析の候補に近くの場所の名前を借りるため）。正確な距離は呼び出し側で測る。
   */
  suspend fun namedPlacesNear(latitude: Double, longitude: Double): List<NamedPlace>
}
