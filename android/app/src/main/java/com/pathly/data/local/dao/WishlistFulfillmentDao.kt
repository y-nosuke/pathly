package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import kotlinx.coroutines.flow.Flow
import java.util.Date

/** 入れた後（到着が `wishlist.createdAt` 以降）の立ち寄りがある行きたい。 */
private const val REACHED =
  "EXISTS (SELECT 1 FROM stops s WHERE s.placeId = w.placeId AND s.arrivalTime >= w.createdAt)"

/** 行きたい w を終わらせる立ち寄り（入れた後の最初の到着）。 */
private const val FIRST_REACHING_STOP =
  "SELECT s.id FROM stops s WHERE s.placeId = w.placeId AND s.arrivalTime >= w.createdAt ORDER BY s.arrivalTime, s.id LIMIT 1"

/**
 * 終わらせた立ち寄りを失った履歴 f（→ adr/0065）。立ち寄りで終わった行のうち、指す立ち寄りが消えた・
 * ほかの場所へ移った・到着が入れた日時より前になったもの。記録なしで行った行は立ち寄りを指さないので入らない。
 */
private const val LOST =
  "f.source = 'STOP' AND NOT EXISTS (SELECT 1 FROM stops s WHERE s.id = f.stopId " +
    "AND s.placeId = f.placeId AND s.arrivalTime >= f.wishedAt)"

/** f より後に入れた回が同じ場所にある（f を戻すと、後の回と同じ立ち寄りで二重に数えてしまう）。 */
private const val HAS_LATER =
  "EXISTS (SELECT 1 FROM wishlist_fulfillments g WHERE g.placeId = f.placeId AND g.wishedAt > f.wishedAt)"

/**
 * 行きたいの履歴（→ [WishlistFulfillmentEntity]）。
 */
@Dao
interface WishlistFulfillmentDao {

  /**
   * 行きたいを立ち寄りの記録に合わせる。立ち寄りを足す・消す・付け替える・期間を変える・戻す、のどれの後にも呼ぶ。
   *
   * 1. 終わらせた立ち寄りを失った履歴を消し、行きたいに戻す（入れた日時・優先度は履歴から → adr/0065）。
   *    その場所がもう入れ直していま行きたいなら、または後の回があるなら、履歴を消すだけ。
   * 2. 入れた後の立ち寄りがある行きたいを、履歴へ移して wishlist から消す（`fulfilledAt` はその中で最初の
   *    立ち寄りの到着時刻・その立ち寄りを指す → adr/0036）。1 で戻した行きたいも、ほかに入れた後の立ち寄りが
   *    残っていれば、ここで改めて終わる。
   *
   * どの場所の立ち寄りが変わったかを問わず全部を見る（行きたいと履歴は数が少なく、立ち寄りは id・placeId で引けるので軽い）。
   */
  @Transaction
  suspend fun reconcileWithStops(now: Date): WishReconcileResult {
    val restored = countLostRestorable()
    val lost = countLost()
    if (lost > 0) {
      restoreLostWishes(now)
      deleteLost()
    }
    val fulfilled = countReachedWishes()
    if (fulfilled > 0) {
      insertReachedWishes()
      deleteReachedWishes()
    }
    return WishReconcileResult(lost = lost, restored = restored, fulfilled = fulfilled)
  }

  @Query("SELECT COUNT(*) FROM wishlist_fulfillments f WHERE $LOST")
  suspend fun countLost(): Int

  @Query(
    "SELECT COUNT(DISTINCT f.placeId) FROM wishlist_fulfillments f WHERE $LOST AND NOT $HAS_LATER " +
      "AND NOT EXISTS (SELECT 1 FROM wishlist w WHERE w.placeId = f.placeId)",
  )
  suspend fun countLostRestorable(): Int

  /** 失った履歴のうち、その場所の最後の回を行きたいに戻す（いま行きたいなら UNIQUE で入らない）。 */
  @Query(
    "INSERT OR IGNORE INTO wishlist (placeId, priority, createdAt, updatedAt) " +
      "SELECT f.placeId, f.priority, f.wishedAt, :now FROM wishlist_fulfillments f WHERE $LOST AND NOT $HAS_LATER",
  )
  suspend fun restoreLostWishes(now: Date)

  @Query("DELETE FROM wishlist_fulfillments WHERE id IN (SELECT f.id FROM wishlist_fulfillments f WHERE $LOST)")
  suspend fun deleteLost()

  @Query("SELECT COUNT(*) FROM wishlist w WHERE $REACHED")
  suspend fun countReachedWishes(): Int

  @Query(
    "INSERT INTO wishlist_fulfillments (placeId, priority, wishedAt, fulfilledAt, source, stopId) " +
      "SELECT w.placeId, w.priority, w.createdAt, " +
      "(SELECT s2.arrivalTime FROM stops s2 WHERE s2.id = ($FIRST_REACHING_STOP)), 'STOP', ($FIRST_REACHING_STOP) " +
      "FROM wishlist w WHERE $REACHED",
  )
  suspend fun insertReachedWishes()

  @Query("DELETE FROM wishlist WHERE id IN (SELECT w.id FROM wishlist w WHERE $REACHED)")
  suspend fun deleteReachedWishes()

  /**
   * 記録の無い訪問で、いまの行きたい [wishlistId] を「行った」として終わらせる（→ adr/0064）。
   * 履歴へ移して wishlist から消し、立ち寄りの無い場所なら手動の訪問済みの印も付ける（すでにあれば付け直さない）。
   *
   * @param priority 履歴に残す優先度（編集で直していればその値）。
   * @param fulfilledAt 行った日。分からなければ null。
   * @return 終わらせたら true（その行きたいがもう無ければ false で、何もしない）。
   */
  @Transaction
  suspend fun fulfillWithoutStop(wishlistId: Long, priority: Int, fulfilledAt: Date?, now: Date): Boolean {
    val placeId = placeIdOfWish(wishlistId) ?: return false
    insertFromWish(wishlistId, priority, fulfilledAt)
    deleteWish(wishlistId)
    markVisitedIfNoStops(placeId, now)
    return true
  }

  @Query("SELECT placeId FROM wishlist WHERE id = :wishlistId")
  suspend fun placeIdOfWish(wishlistId: Long): Long?

  @Query(
    "INSERT INTO wishlist_fulfillments (placeId, priority, wishedAt, fulfilledAt, source, stopId) " +
      "SELECT placeId, :priority, createdAt, :fulfilledAt, 'UNRECORDED', NULL FROM wishlist WHERE id = :wishlistId",
  )
  suspend fun insertFromWish(wishlistId: Long, priority: Int, fulfilledAt: Date?)

  @Query("DELETE FROM wishlist WHERE id = :wishlistId")
  suspend fun deleteWish(wishlistId: Long)

  @Query(
    "INSERT OR IGNORE INTO visited_places (placeId, markedAt) " +
      "SELECT :placeId, :now WHERE NOT EXISTS (SELECT 1 FROM stops WHERE placeId = :placeId)",
  )
  suspend fun markVisitedIfNoStops(placeId: Long, now: Date)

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

/** [WishlistFulfillmentDao.reconcileWithStops] の結果。 */
data class WishReconcileResult(
  /** 終わらせた立ち寄りを失って消した履歴の件数。 */
  val lost: Int,
  /** そのうち行きたいに戻した場所の数（入れた後の立ち寄りがほかにあれば、同じ見直しの中でまた終わる）。 */
  val restored: Int,
  /** 立ち寄りで終わらせた行きたいの件数。 */
  val fulfilled: Int,
)

/** [WishlistFulfillmentDao.observeHistory] の 1 行。 */
data class WishFulfillmentRow(
  val id: Long,
  val source: String,
  val fulfilledAt: Date?,
  val trackId: Long?,
  val trackName: String?,
  val trackStartTime: Date?,
)
