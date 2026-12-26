package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.pathly.data.local.entity.GoogleMapPoiEntity
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GooglePlaceWithCategory
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.VisitedPlaceEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の集約（`com.pathly.domain.place.Place`）を丸ごと読み書きするための問い合わせ（→ `RoomPlaceRepository`）。
 * 読むのは場所の id の一覧でまとめて（問い合わせの回数を場所の数に比例させない）、書くのは変わった行だけ。
 *
 * 行きたいの見直し（ポリシー）が読む、立ち寄りの事実と見直す候補もここに置く。
 */
@Dao
interface PlaceAggregateDao {

  // ---- 読む ----

  @Query("SELECT * FROM places WHERE id IN (:placeIds)")
  suspend fun places(placeIds: List<Uuid>): List<PlaceEntity>

  @Transaction
  @Query("SELECT * FROM google_places WHERE placeId IN (:placeIds)")
  suspend fun googlePlaces(placeIds: List<Uuid>): List<GooglePlaceWithCategory>

  @Query("SELECT * FROM google_map_pois WHERE placeId IN (:placeIds) ORDER BY mapPoiId")
  suspend fun mapPois(placeIds: List<Uuid>): List<GoogleMapPoiEntity>

  @Query("SELECT * FROM place_resolutions WHERE placeId IN (:placeIds)")
  suspend fun resolutions(placeIds: List<Uuid>): List<PlaceResolutionEntity>

  @Query("SELECT * FROM wishlist WHERE placeId IN (:placeIds)")
  suspend fun wishes(placeIds: List<Uuid>): List<WishlistEntity>

  @Query("SELECT * FROM visited_places WHERE placeId IN (:placeIds)")
  suspend fun visitedMarks(placeIds: List<Uuid>): List<VisitedPlaceEntity>

  @Query("SELECT * FROM wishlist_fulfillments WHERE placeId IN (:placeIds)")
  suspend fun fulfillments(placeIds: List<Uuid>): List<WishlistFulfillmentEntity>

  // ---- 書く（場所） ----

  @Insert
  suspend fun insertPlace(place: PlaceEntity)

  @Update
  suspend fun updatePlace(place: PlaceEntity)

  /** 場所を消す（集約の中の行は CASCADE で一緒に消える。立ち寄り・計画の行は確認を遅らせた外部キーなので、コミットまでに直す）。 */
  @Query("DELETE FROM places WHERE id = :placeId")
  suspend fun deletePlace(placeId: Uuid)

  // ---- 書く（施設・解決の状態） ----

  /** 施設の紐付けを書く。同じ施設をほかの場所が持っていれば UNIQUE の違反で失敗する（→ [GooglePlaceDao.upsert]・adr/0025）。 */
  @Upsert
  suspend fun upsertGooglePlace(googlePlace: GooglePlaceEntity)

  @Query("DELETE FROM google_places WHERE placeId = :placeId")
  suspend fun deleteGooglePlace(placeId: Uuid)

  /** 地図のアイコンの ID を足す。ほかの場所が持っていれば主キーの違反で失敗する（黙って付け替えない）。 */
  @Insert
  suspend fun insertMapPois(rows: List<GoogleMapPoiEntity>)

  @Query("DELETE FROM google_map_pois WHERE placeId = :placeId")
  suspend fun deleteMapPois(placeId: Uuid)

  @Upsert
  suspend fun upsertResolution(resolution: PlaceResolutionEntity)

  @Query("DELETE FROM place_resolutions WHERE placeId = :placeId")
  suspend fun deleteResolution(placeId: Uuid)

  // ---- 書く（行きたい・訪問済みの印・履歴） ----

  @Insert
  suspend fun insertWish(wish: WishlistEntity)

  @Update
  suspend fun updateWish(wish: WishlistEntity)

  @Query("DELETE FROM wishlist WHERE placeId = :placeId")
  suspend fun deleteWish(placeId: Uuid)

  @Insert
  suspend fun insertVisitedMark(mark: VisitedPlaceEntity)

  @Query("DELETE FROM visited_places WHERE placeId = :placeId")
  suspend fun deleteVisitedMark(placeId: Uuid)

  @Insert
  suspend fun insertFulfillments(rows: List<WishlistFulfillmentEntity>)

  @Update
  suspend fun updateFulfillments(rows: List<WishlistFulfillmentEntity>)

  @Query("DELETE FROM wishlist_fulfillments WHERE id IN (:ids)")
  suspend fun deleteFulfillments(ids: List<Uuid>)

  // ---- 場所の確保（寄せ先） ----

  /**
   * 矩形に入る場所のアンカー（作った順。同じ日時なら id 順 → adr/0077。寄せ先を探す前段の絞り込み。正確な距離は呼び出し側で測る）。座標の索引が効くので、場所が増えても全表走査にならない。
   * 見るのは `places` の**アンカー**（同定用・不変）。表示座標（Google 由来）は見ない（→ adr/0023）。
   */
  @Query(
    "SELECT id, latitude, longitude FROM places " +
      "WHERE latitude BETWEEN :minLatitude AND :maxLatitude " +
      "AND longitude BETWEEN :minLongitude AND :maxLongitude " +
      "ORDER BY createdAt, id",
  )
  suspend fun anchorsInBounds(minLatitude: Double, maxLatitude: Double, minLongitude: Double, maxLongitude: Double): List<PlaceAnchorRow>

  /**
   * [anchorsInBounds] と同じ絞り込み・同じ順に、表示名（自分で付けた名前・施設名・住所の順）を添えたもの。
   * 「今ここを立ち寄り」のシートで寄せ先の候補を見せるのに使う（押したときに 1 度だけ引く）。
   */
  @Query(
    "SELECT p.id AS id, p.latitude AS latitude, p.longitude AS longitude, COALESCE(p.name, $GOOGLE_NAME, g.address) AS name, " +
      "g.googlePlaceId AS googlePlaceId " +
      "FROM places p LEFT JOIN google_places g ON g.placeId = p.id " +
      "WHERE p.latitude BETWEEN :minLatitude AND :maxLatitude " +
      "AND p.longitude BETWEEN :minLongitude AND :maxLongitude " +
      "ORDER BY p.createdAt, p.id",
  )
  suspend fun namedAnchorsInBounds(minLatitude: Double, maxLatitude: Double, minLongitude: Double, maxLongitude: Double): List<NamedPlaceAnchorRow>

  /** [placeId] の場所を、[namedAnchorsInBounds] と同じ形で。無ければ null。 */
  @Query(
    "SELECT p.id AS id, p.latitude AS latitude, p.longitude AS longitude, COALESCE(p.name, $GOOGLE_NAME, g.address) AS name, " +
      "g.googlePlaceId AS googlePlaceId " +
      "FROM places p LEFT JOIN google_places g ON g.placeId = p.id WHERE p.id = :placeId",
  )
  suspend fun namedAnchor(placeId: Uuid): NamedPlaceAnchorRow?

  /** [googlePlaceId] の施設を紐付けている場所の id。無ければ null。 */
  @Query("SELECT placeId FROM google_places WHERE googlePlaceId = :googlePlaceId LIMIT 1")
  suspend fun placeIdHolding(googlePlaceId: String): Uuid?

  /** 地図のアイコン [mapPoiId] が指す場所の id。無ければ null。 */
  @Query("SELECT placeId FROM google_map_pois WHERE mapPoiId = :mapPoiId")
  suspend fun placeIdHoldingMapPoi(mapPoiId: String): Uuid?

  // ---- 行きたいの見直しが読む事実 ----

  /** [placeIds] の場所の立ち寄り（id・場所・到着時刻）。 */
  @Query("SELECT id, placeId, arrivalTime FROM stops WHERE placeId IN (:placeIds)")
  suspend fun stopArrivals(placeIds: List<Uuid>): List<StopArrivalRow>

  /** [placeId] の場所の立ち寄りがある経路（場所をまとめたとき、立ち寄りを付け替える経路）。 */
  @Query("SELECT DISTINCT trackId FROM stops WHERE placeId = :placeId")
  suspend fun trackIdsWithStopsAt(placeId: Uuid): List<Uuid>

  /** [placeId] の場所を指す計画の行の数（場所を消す前に、付け替え・消し忘れが無いかを確かめる）。 */
  @Query("SELECT COUNT(*) FROM plan_items WHERE placeId = :placeId")
  suspend fun countPlanItemsAt(placeId: Uuid): Int
}

/** [PlaceAggregateDao.anchorsInBounds] の 1 行。 */
data class PlaceAnchorRow(val id: Uuid, val latitude: Double, val longitude: Double)

/** [PlaceAggregateDao.namedAnchorsInBounds] の 1 行。 */
data class NamedPlaceAnchorRow(val id: Uuid, val latitude: Double, val longitude: Double, val name: String?, val googlePlaceId: String?)

/** [PlaceAggregateDao.stopArrivals] の 1 行。 */
data class StopArrivalRow(val id: Uuid, val placeId: Uuid, val arrivalTime: Date)
