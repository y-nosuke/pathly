package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.pathly.data.local.entity.PlaceVisitRow
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.local.entity.StopWithPlace
import com.pathly.data.local.entity.TrackStopCategory
import com.pathly.data.local.entity.TrackStopCount
import com.pathly.data.local.entity.TrackStopRegion
import kotlinx.coroutines.flow.Flow
import java.util.Date
import kotlin.uuid.Uuid

@Dao
interface StopDao {

  @Insert
  suspend fun insert(stop: StopEntity)

  @Query("SELECT COUNT(*) FROM stops WHERE trackId = :trackId")
  suspend fun countByTrack(trackId: Uuid): Int

  /** 経路ごとの立ち寄り件数（一覧の件数表示・並べ替え用）。立ち寄り0件の経路は行が出ない。 */
  @Query("SELECT trackId, COUNT(*) AS count FROM stops GROUP BY trackId")
  fun observeStopCountsByTrack(): Flow<List<TrackStopCount>>

  /**
   * 経路ごとに、立ち寄った場所の業種（一覧の業種での絞り込み用）。同じ経路・同じ業種は 1 行にまとめる。
   * 施設情報が無い場所は hasGoogleInfo が false で出る（未分類）。
   */
  @Query(
    "SELECT DISTINCT s.trackId AS trackId, (g.placeId IS NOT NULL) AS hasGoogleInfo, c.code AS categoryCode " +
      "FROM stops s LEFT JOIN google_places g ON g.placeId = s.placeId " +
      "LEFT JOIN google_place_categories c ON c.id = g.categoryId",
  )
  fun observeStopCategoriesByTrack(): Flow<List<TrackStopCategory>>

  /**
   * 経路ごとに、立ち寄った場所の地域（一覧の地域での絞り込み用）。同じ経路・同じ地域は 1 行にまとめる。
   * 地域をまだ引いていない場所は都道府県も市区町村も null で出る（地域不明）。
   */
  @Query(
    "SELECT DISTINCT s.trackId AS trackId, p.countryCode AS countryCode, p.prefecture AS prefecture, p.city AS city " +
      "FROM stops s INNER JOIN places p ON p.id = s.placeId",
  )
  fun observeStopRegionsByTrack(): Flow<List<TrackStopRegion>>

  /** 指定した立ち寄りの実体（削除前のスナップショット取得・取り消し復元に使う）。 */
  @Query("SELECT * FROM stops WHERE id IN (:stopIds)")
  suspend fun getByIds(stopIds: List<Uuid>): List<StopEntity>

  /** その経路の立ち寄り実体（再解析の重複判定で時間帯を参照する）。 */
  @Query("SELECT * FROM stops WHERE trackId = :trackId")
  suspend fun getByTrack(trackId: Uuid): List<StopEntity>

  /** その場所への訪問の総数（経路を問わない）。0 かつ行きたい登録も無ければ場所ごと回収してよい。 */
  @Query("SELECT COUNT(*) FROM stops WHERE placeId = :placeId")
  suspend fun countByPlace(placeId: Uuid): Int

  @Transaction
  @Query("SELECT * FROM stops WHERE trackId = :trackId ORDER BY arrivalTime ASC")
  fun getStopsWithPlaceByTrack(trackId: Uuid): Flow<List<StopWithPlace>>

  /**
   * その場所への立ち寄りの一覧（お出掛けと一緒に）。新しい順（同じお出掛けの中は後の到着が先）。
   * 「場所→関連経路の一覧」と、場所の編集の「行った」で立ち寄りを選ぶのに使う。
   */
  @Query(
    "SELECT s.id AS stopId, s.trackId AS trackId, t.startTime AS trackStartTime, t.name AS trackName, " +
      "s.arrivalTime AS arrivalTime, s.departureTime AS departureTime, s.note AS note " +
      "FROM stops s INNER JOIN gps_tracks t ON t.id = s.trackId " +
      "WHERE s.placeId = :placeId " +
      "ORDER BY t.startTime DESC, s.arrivalTime DESC",
  )
  fun getVisitsForPlace(placeId: Uuid): Flow<List<PlaceVisitRow>>
}
