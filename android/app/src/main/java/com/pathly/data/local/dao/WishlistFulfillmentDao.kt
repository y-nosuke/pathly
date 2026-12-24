package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import kotlinx.coroutines.flow.Flow
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 行きたいの履歴（→ [WishlistFulfillmentEntity]）。
 */
@Dao
interface WishlistFulfillmentDao {

  @Insert
  suspend fun insertAll(items: List<WishlistFulfillmentEntity>)

  /**
   * その place の「行きたいで行った」の回ごとの一覧（終わらせた立ち寄りのお出掛けと一緒に）。
   * 新しい順。行った日の分からない回は、行きたいに入れた日（行ったのはそれより後）の位置に並べる。
   */
  @Query(
    "SELECT f.id AS id, f.source AS source, f.wishedAt AS wishedAt, f.priority AS priority, f.fulfilledAt AS fulfilledAt, f.stopId AS stopId, s.trackId AS trackId, " +
      "t.name AS trackName, t.startTime AS trackStartTime " +
      "FROM wishlist_fulfillments f LEFT JOIN stops s ON s.id = f.stopId LEFT JOIN gps_tracks t ON t.id = s.trackId " +
      "WHERE f.placeId = :placeId ORDER BY COALESCE(f.fulfilledAt, f.wishedAt) DESC, f.id DESC",
  )
  fun observeHistory(placeId: Uuid): Flow<List<WishFulfillmentRow>>

  /** その place の履歴（場所を消すときの控え＝取り消しでの復元に使う）。 */
  @Query("SELECT * FROM wishlist_fulfillments WHERE placeId = :placeId")
  suspend fun getByPlaceId(placeId: Uuid): List<WishlistFulfillmentEntity>

  /** その place に履歴があるか（自動回収・自動統合の可否判定に使う）。 */
  @Query("SELECT COUNT(*) FROM wishlist_fulfillments WHERE placeId = :placeId")
  suspend fun countByPlace(placeId: Uuid): Int
}

/** [WishlistFulfillmentDao.observeHistory] の 1 行。 */
data class WishFulfillmentRow(
  val id: Uuid,
  val source: String,
  val wishedAt: Date,
  val priority: Int,
  val fulfilledAt: Date?,
  val stopId: Uuid?,
  val trackId: Uuid?,
  val trackName: String?,
  val trackStartTime: Date?,
)
