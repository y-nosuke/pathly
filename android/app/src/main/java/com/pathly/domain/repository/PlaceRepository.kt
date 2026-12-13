package com.pathly.domain.repository

import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.SameFacilityPending
import kotlinx.coroutines.flow.Flow

/**
 * 場所（places）の登録・同定・命名・まとめるを担う。
 * 命名は「記録中（自動）」「場所を取得ボタン」「オンライン復帰後のキャッチアップ」で行う。
 * 立ち寄りは [StopRepository]、記録中の立ち寄り中は記録中の集約（`RecordingUseCase`・`RecordingQueries`）。
 * 詳細は docs/designs/places-and-stops.md を参照。分け方は adr/0049。
 */
interface PlaceRepository {

  /** 地図の「登録済みの場所」表示用に、全 place（USER・DETECTED）を最小情報でリアクティブに取得する。 */
  fun observeRegisteredPlaces(): Flow<List<RegisteredPlace>>

  /** その経路の未取得（googlePlaceId 無し）の place 件数（「場所を取得」ボタン表示用）。 */
  fun unresolvedCountForTrack(trackId: Long): Flow<Int>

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

  /**
   * 座標の近くの POI 候補を複数返す（距離が近い順）。手動追加の「候補から選ぶ」に使う。
   * 最寄り1件だけの自動命名と違い、隣接する別施設の取り違えを避けてユーザーに選ばせる。
   * オフライン・失敗時は空リスト。
   */
  suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult>

  /**
   * その経路の未取得（googlePlaceId 無し）の place を Places で取り直す（手動「場所を取得」）。
   *
   * 返すのは「**同じ施設を既に他の場所が持っていたため、施設情報を付けなかった**」件数
   * （→ adr/0025）。押しても何も起きなかったように見えるので、呼び出し側で理由を伝えるために使う。
   */
  suspend fun resolveUnresolvedNames(trackId: Long): Int

  /**
   * ある経路の場所のうち、同じ施設の相手がいて、まとめるか別のまま残すかをまだ決めていないもの
   * （経路詳細の「確認待ち」 → adr/0037）。決めたり相手が消えたりすると外れる。
   */
  fun observeSameFacilityPending(trackId: Long): Flow<List<SameFacilityPending>>

  /**
   * 同じ施設の相手がいても、施設情報なしで別の場所として残す（→ adr/0037）。
   * 以後は聞かず、「未取得」にも数えず、Google に問い合わせ直さない。
   */
  suspend fun keepAsSeparatePlace(placeId: Long)

  /**
   * 全経路で、まだ一度も解決していない立ち寄り場所をまとめて名前解決する（オンライン復帰後のキャッチアップ）。
   * オフライン記録などで未解決のまま残った place を拾う。オフライン時は各 place で no-op（課金なし）。
   *
   * **失敗時は例外を投げる**（再試行するかは呼び出し元が決める）。
   */
  suspend fun resolveAllUnresolvedNames()
}
