package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GooglePlaceWithCategory
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.VisitedPlaceEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import java.util.Date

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
  suspend fun places(placeIds: List<Long>): List<PlaceEntity>

  @Transaction
  @Query("SELECT * FROM google_places WHERE placeId IN (:placeIds)")
  suspend fun googlePlaces(placeIds: List<Long>): List<GooglePlaceWithCategory>

  @Query("SELECT * FROM place_resolutions WHERE placeId IN (:placeIds)")
  suspend fun resolutions(placeIds: List<Long>): List<PlaceResolutionEntity>

  @Query("SELECT * FROM wishlist WHERE placeId IN (:placeIds)")
  suspend fun wishes(placeIds: List<Long>): List<WishlistEntity>

  @Query("SELECT * FROM visited_places WHERE placeId IN (:placeIds)")
  suspend fun visitedMarks(placeIds: List<Long>): List<VisitedPlaceEntity>

  @Query("SELECT * FROM wishlist_fulfillments WHERE placeId IN (:placeIds)")
  suspend fun fulfillments(placeIds: List<Long>): List<WishlistFulfillmentEntity>

  // ---- 書く（場所） ----

  @Insert
  suspend fun insertPlace(place: PlaceEntity): Long

  @Update
  suspend fun updatePlace(place: PlaceEntity)

  /** 場所を消す（集約の中の行は CASCADE で一緒に消える。立ち寄り・計画の行は確認を遅らせた外部キーなので、コミットまでに直す）。 */
  @Query("DELETE FROM places WHERE id = :placeId")
  suspend fun deletePlace(placeId: Long)

  // ---- 書く（施設・解決の状態） ----

  /** 施設の紐付けを書く。同じ施設をほかの場所が持っていれば UNIQUE の違反で失敗する（→ [GooglePlaceDao.upsert]・adr/0025）。 */
  @Upsert
  suspend fun upsertGooglePlace(googlePlace: GooglePlaceEntity)

  @Query("DELETE FROM google_places WHERE placeId = :placeId")
  suspend fun deleteGooglePlace(placeId: Long)

  @Upsert
  suspend fun upsertResolution(resolution: PlaceResolutionEntity)

  @Query("DELETE FROM place_resolutions WHERE placeId = :placeId")
  suspend fun deleteResolution(placeId: Long)

  // ---- 書く（行きたい・訪問済みの印・履歴） ----

  @Insert
  suspend fun insertWish(wish: WishlistEntity): Long

  @Update
  suspend fun updateWish(wish: WishlistEntity)

  @Query("DELETE FROM wishlist WHERE placeId = :placeId")
  suspend fun deleteWish(placeId: Long)

  @Insert
  suspend fun insertVisitedMark(mark: VisitedPlaceEntity): Long

  @Query("DELETE FROM visited_places WHERE placeId = :placeId")
  suspend fun deleteVisitedMark(placeId: Long)

  @Insert
  suspend fun insertFulfillments(rows: List<WishlistFulfillmentEntity>)

  @Update
  suspend fun updateFulfillments(rows: List<WishlistFulfillmentEntity>)

  @Query("DELETE FROM wishlist_fulfillments WHERE id IN (:ids)")
  suspend fun deleteFulfillments(ids: List<Long>)

  // ---- 場所の確保（新しい id・寄せ先） ----

  /**
   * いちばん大きい場所の id（`places` は AUTOINCREMENT なので、消した場所の id も `sqlite_sequence` に残る）。
   * 次の id はこれ + 1（→ `RoomPlaceRepository.nextId`・adr/0073）。消した id を使い直さない。
   */
  @Query(
    "SELECT MAX(" +
      "COALESCE((SELECT seq FROM sqlite_sequence WHERE name = 'places'), 0), " +
      "COALESCE((SELECT MAX(id) FROM places), 0))",
  )
  suspend fun lastPlaceId(): Long

  /**
   * 矩形に入る場所のアンカー（id 順。寄せ先を探す前段の絞り込み。正確な距離は呼び出し側で測る）。座標の索引が効くので、場所が増えても全表走査にならない。
   * 見るのは `places` の**アンカー**（同定用・不変）。表示座標（Google 由来）は見ない（→ adr/0023）。
   */
  @Query(
    "SELECT id, latitude, longitude FROM places " +
      "WHERE latitude BETWEEN :minLatitude AND :maxLatitude " +
      "AND longitude BETWEEN :minLongitude AND :maxLongitude " +
      "ORDER BY id",
  )
  suspend fun anchorsInBounds(minLatitude: Double, maxLatitude: Double, minLongitude: Double, maxLongitude: Double): List<PlaceAnchorRow>

  /** [googlePlaceId] の施設を紐付けている場所の id。無ければ null。 */
  @Query("SELECT placeId FROM google_places WHERE googlePlaceId = :googlePlaceId LIMIT 1")
  suspend fun placeIdHolding(googlePlaceId: String): Long?

  // ---- 行きたいの見直しが読む事実 ----

  /** [placeIds] の場所の立ち寄り（id・場所・到着時刻）。 */
  @Query("SELECT id, placeId, arrivalTime FROM stops WHERE placeId IN (:placeIds)")
  suspend fun stopArrivals(placeIds: List<Long>): List<StopArrivalRow>

  /** [placeId] の場所の立ち寄りがある経路（場所をまとめたとき、立ち寄りを付け替える経路）。 */
  @Query("SELECT DISTINCT trackId FROM stops WHERE placeId = :placeId")
  suspend fun trackIdsWithStopsAt(placeId: Long): List<Long>

  /** [placeId] の場所を指す計画の行の数（場所を消す前に、付け替え・消し忘れが無いかを確かめる）。 */
  @Query("SELECT COUNT(*) FROM plan_items WHERE placeId = :placeId")
  suspend fun countPlanItemsAt(placeId: Long): Int
}

/** [PlaceAggregateDao.anchorsInBounds] の 1 行。 */
data class PlaceAnchorRow(val id: Long, val latitude: Double, val longitude: Double)

/** [PlaceAggregateDao.stopArrivals] の 1 行。 */
data class StopArrivalRow(val id: Long, val placeId: Long, val arrivalTime: Date)
