package com.pathly.domain.repository

import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceRegistration
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.Priority
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.WishFulfillment
import kotlinx.coroutines.flow.Flow
import java.util.Date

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
   * 座標から場所を登録する（地図タップ・検索）。find-or-create（30m）で場所を同定し、
   * [name] が非空で場所が未命名なら名前（ユーザー名）を設定し、[note] があればメモも設定する。
   * [googlePlaceId]（POI タップ・検索由来）があれば Google データ（カテゴリ・住所）を取得して
   * `google_places` に保存する（詳細でカテゴリ表示・Google マップで施設ページを開けるようにする）。
   * 行きたい登録はしない。返り値は place の id。
   *
   * 名前は出どころで列を分ける（[com.pathly.domain.model.Place] の設計）。
   * @param name ユーザーが自分で入力した名前 → `places.name`。Google が付けた名前を入れないこと。
   * @param googleName 施設名が分かっているとき（POI タップ）→ `google_places.name`。
   *   施設情報の取得に失敗しても、これがあれば未命名にならない。
   */
  suspend fun registerPlace(
    latitude: Double,
    longitude: Double,
    name: String?,
    note: String? = null,
    googlePlaceId: String? = null,
    // true のとき座標30m同定をせず必ず新しい place を作る（近接確認で「新規」/ 表示ONでそのまま登録）。
    forceNewPlace: Boolean = false,
    // 施設情報を取得済みなら渡す（キーワード検索の結果）。Google を引き直さない。
    knownDetails: PlaceSearchResult? = null,
    googleName: String? = null,
  ): PlaceRegistration

  /**
   * 手動登録の近接確認用: 近く（検出半径 50m）の既存の場所を、近い順に全部返す（無ければ空）。
   * 地図に見えていない（表示 OFF・絞り込みで隠れた）ものが近接確認の対象になる。
   */
  suspend fun findNearbyPlaces(latitude: Double, longitude: Double): List<RegisteredPlace>

  /**
   * 既存の場所を、検索で選んだ Google 施設に紐付ける（`googlePlaceId` を持たない場所の情報補完）。
   * `google_places`（名前・住所・カテゴリ・place ID）を上書き保存し、`place_resolutions` に解決記録を残し、
   * 暫定の座標を施設の正確な座標へ置き換える。places.name（ユーザー名）は触らない。
   * オフライン記録の未解決・手動登録で ID の無い場所を、確実に Google と結びつける手段（「Googleで情報を取得」）。
   *
   * **同じ施設を他の場所が既に持っていたら紐付けず false を返す。**同じ施設を 2 つの場所が持つと
   * 「この施設の場所はどれか」の答えがブレるため（→ adr/0025）。まとめるかはユーザーの判断なので、
   * 勝手には寄せない。断ったときは相手を記録し、場所詳細の「確認待ち」から選んでもらう（→ adr/0037）。
   */
  suspend fun linkPlaceToGoogle(placeId: Long, result: PlaceSearchResult): Boolean

  /**
   * [googlePlaceId] の施設を、[exceptPlaceId] 以外の場所がもう持っていればその場所（無ければ null）。
   * 場所の編集で施設を選んだ直後に、同じ施設の場所があるかを確かめる（→ docs/specs/places.md の「同じ施設の場所が 2 つになったとき」）。
   */
  suspend fun placeHoldingFacility(googlePlaceId: String, exceptPlaceId: Long): SameFacilityPlace?

  /** 座標の近くの POI 候補を返す（場所詳細で「Googleで情報を取得」時の候補提示に使う）。 */
  suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult>

  /** 場所の名前（ユーザー名）を手動で設定・変更する（空文字なら未命名に戻す）。 */
  suspend fun renamePlace(placeId: Long, name: String)

  /** 場所のメモ（places.note）を更新する（空文字なら null に戻す）。 */
  suspend fun updatePlaceNote(placeId: Long, note: String?)

  /** その場所を「行きたい」に登録する。既に登録済みなら既存の wishlist id を返す。 */
  suspend fun addToWishlist(placeId: Long, priority: Priority): Long

  /** 行きたいの優先度を更新する。 */
  suspend fun updateWishlist(id: Long, priority: Priority)

  /**
   * 手動の「訪問済み」を付け外しする。**行きたい登録とは独立**（adr/0020）なので、
   * wishlist ではなく place を指す。立ち寄り記録がある場所はそれ自体で訪問済みなので、
   * 呼び出し側で印を触らせないこと（UI で切替を出さない）。
   */
  suspend fun setVisited(placeId: Long, visited: Boolean)

  /**
   * 記録の無い訪問で、いまの行きたい [wishlistId] を「行った」として終わらせる（→ adr/0064）。
   * 行きたいから外して履歴に 1 回として残し、立ち寄りの無い場所なら訪問済みの印も付ける。
   * 旗を外す（[removeFromWishlist]、行かずにやめた）とは違い、「行きたいで行った回数」に入る。
   *
   * @param priority 履歴に残す優先度（編集で直していればその値）。
   * @param fulfilledAt 行った日。分からなければ null。
   * @return 終えたら true。その行きたいがもう無ければ（立ち寄りの記録で先に終わっていた など）false で、何もしない。
   */
  suspend fun fulfillWishWithoutStop(wishlistId: Long, priority: Priority, fulfilledAt: Date?): Boolean

  /** 「行きたい」から外す（wishlist 行のみ削除。場所 place は残す）。 */
  suspend fun removeFromWishlist(id: Long)

  /**
   * 場所そのものを削除する（行きたい登録・解決ログは CASCADE で一緒に消える）。
   * **立ち寄り（stops）がある場所は消さない**方針のため、呼び出し側で stops のある場所は
   * 削除させないこと（UI で非活性）。stops がある place を渡すと FK 制約で失敗する。
   * 取り消し（[undoLastPlaceDeletion]）用に、直近の削除内容を1件だけ控える。
   */
  suspend fun deletePlace(placeId: Long)

  /**
   * 直近の [deletePlace] を取り消し、消した場所・行きたい登録・解決ログを
   * **元のIDのまま**復元する。控えが無ければ何もしない。復元したら true を返す。
   */
  suspend fun undoLastPlaceDeletion(): Boolean
}
