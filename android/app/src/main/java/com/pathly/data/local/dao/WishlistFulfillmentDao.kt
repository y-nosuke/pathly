package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import kotlinx.coroutines.flow.Flow
import java.util.Date

/**
 * 行きたいの履歴（→ [WishlistFulfillmentEntity]）。
 */
@Dao
interface WishlistFulfillmentDao {

  @Insert
  suspend fun insertAll(items: List<WishlistFulfillmentEntity>)

  /**
   * 立ち寄りをまとめたとき、吸い込まれる立ち寄りを指す履歴を、残る立ち寄りへ指し直す（まとめても訪問は残るので、
   * 終わらせた立ち寄りを失ったことにしない → adr/0065）。
   */
  @Query("UPDATE wishlist_fulfillments SET stopId = :intoStopId WHERE stopId IN (:fromStopIds)")
  suspend fun repointStops(fromStopIds: List<Long>, intoStopId: Long)

  /** 立ち寄りを変える前の控え（取り消しで戻す → adr/0065）。 */
  @Query("SELECT * FROM wishlist_fulfillments WHERE placeId IN (:placeIds)")
  suspend fun getByPlaces(placeIds: List<Long>): List<WishlistFulfillmentEntity>

  @Query("DELETE FROM wishlist_fulfillments WHERE placeId IN (:placeIds)")
  suspend fun deleteByPlaces(placeIds: List<Long>)

  /**
   * その place の「行きたいで行った」の回ごとの一覧（終わらせた立ち寄りのお出掛けと一緒に）。
   * 新しい順で、行った日の分からない回は最後。
   */
  @Query(
    "SELECT f.id AS id, f.source AS source, f.fulfilledAt AS fulfilledAt, s.trackId AS trackId, " +
      "t.name AS trackName, t.startTime AS trackStartTime " +
      "FROM wishlist_fulfillments f LEFT JOIN stops s ON s.id = f.stopId LEFT JOIN gps_tracks t ON t.id = s.trackId " +
      "WHERE f.placeId = :placeId ORDER BY f.fulfilledAt IS NULL, f.fulfilledAt DESC, f.id DESC",
  )
  fun observeHistory(placeId: Long): Flow<List<WishFulfillmentRow>>

  /** その place の履歴（場所を消すときの控え＝取り消しでの復元に使う）。 */
  @Query("SELECT * FROM wishlist_fulfillments WHERE placeId = :placeId")
  suspend fun getByPlaceId(placeId: Long): List<WishlistFulfillmentEntity>

  /** その place に履歴があるか（自動回収・自動統合の可否判定に使う）。 */
  @Query("SELECT COUNT(*) FROM wishlist_fulfillments WHERE placeId = :placeId")
  suspend fun countByPlace(placeId: Long): Int
}

/** [WishlistFulfillmentDao.observeHistory] の 1 行。 */
data class WishFulfillmentRow(
  val id: Long,
  val source: String,
  val fulfilledAt: Date?,
  val trackId: Long?,
  val trackName: String?,
  val trackStartTime: Date?,
)
