package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.GpsTrackWithPoints
import com.pathly.data.local.entity.TrackListRow
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

@Dao
interface GpsTrackDao {

  @Query("SELECT * FROM gps_tracks ORDER BY startTime DESC")
  fun getAllTracks(): Flow<List<GpsTrackEntity>>

  @Transaction
  @Query("SELECT * FROM gps_tracks ORDER BY startTime DESC")
  fun getAllTracksWithPoints(): Flow<List<GpsTrackWithPoints>>

  /**
   * 履歴一覧用。点はロードせず件数だけを集計する（距離は gps_tracks の焼き込み値を使う）。
   * 点の増減でも再発行されるが、完了済み経路の行は値が変わらないため、
   * 上流の StateFlow が同値を弾いて再描画には至らない。
   */
  @Query(
    "SELECT t.*, (SELECT COUNT(*) FROM gps_points p WHERE p.trackId = t.id) AS pointCount " +
      "FROM gps_tracks t ORDER BY t.startTime DESC",
  )
  fun getTrackListRows(): Flow<List<TrackListRow>>

  /** 完了済み経路の ID（保存済みの補正点を作り直す対象。記録中の経路はサービスが書いているので含めない）。 */
  @Query("SELECT id FROM gps_tracks WHERE isActive = 0")
  suspend fun getFinishedTrackIds(): List<Uuid>

  /**
   * 地図の範囲に入る完了済み経路の ID（記録画面の「経路」）。記録の点が 1 つでも範囲に入るか、立ち寄った場所が
   * 範囲に入る経路。立ち寄りの場所は地図のマーカーと同じく、施設の座標があればそちらで見る。
   *
   * 点は `gps_points(latitude, longitude)` の索引で緯度の幅だけを引くので、全点を読まない。
   * 東経 180 度をまたぐ範囲（[west] > [east]）は経度を 2 つに分けて見る。
   */
  @Query(
    "SELECT id FROM gps_tracks WHERE isActive = 0 AND (" +
      "id IN (SELECT trackId FROM gps_points " +
      "WHERE latitude BETWEEN :south AND :north AND " +
      "((:west <= :east AND longitude BETWEEN :west AND :east) OR " +
      "(:west > :east AND (longitude >= :west OR longitude <= :east)))) " +
      "OR id IN (SELECT s.trackId FROM stops s " +
      "INNER JOIN places p ON p.id = s.placeId " +
      "LEFT JOIN google_places g ON g.placeId = p.id " +
      "WHERE COALESCE(g.latitude, p.latitude) BETWEEN :south AND :north AND " +
      "((:west <= :east AND COALESCE(g.longitude, p.longitude) BETWEEN :west AND :east) OR " +
      "(:west > :east AND (COALESCE(g.longitude, p.longitude) >= :west OR " +
      "COALESCE(g.longitude, p.longitude) <= :east)))))",
  )
  suspend fun getFinishedTrackIdsInBounds(south: Double, west: Double, north: Double, east: Double): List<Uuid>

  /** 距離が未計算の完了済み経路（v11 以前に記録した分のバックフィル対象）。 */
  @Query("SELECT id FROM gps_tracks WHERE isActive = 0 AND totalDistanceMeters IS NULL")
  suspend fun getFinishedTrackIdsWithoutDistance(): List<Uuid>

  @Query("SELECT * FROM gps_tracks WHERE id = :trackId")
  suspend fun getTrackById(trackId: Uuid): GpsTrackEntity?

  @Query("SELECT * FROM gps_tracks WHERE isActive = 1 ORDER BY startTime DESC LIMIT 1")
  suspend fun getActiveTrack(): GpsTrackEntity?

  @Transaction
  @Query("SELECT * FROM gps_tracks WHERE isActive = 1 ORDER BY startTime DESC LIMIT 1")
  fun getActiveTrackWithPoints(): Flow<GpsTrackWithPoints?>

  /**
   * 経路の行を入れる。**アプリの書き込みは経路の集約（`RoomTrackRepository`）を通す**ので、ここはテストの下ごしらえ用
   * （`gps_tracks` を集約の外で書くと、丸ごとの保存で消える）。
   */
  @Insert
  suspend fun insertTrack(track: GpsTrackEntity)

  @Insert
  suspend fun insertTracks(tracks: List<GpsTrackEntity>)

  @Update
  suspend fun updateTrack(track: GpsTrackEntity)

  @Query("SELECT COUNT(*) FROM gps_tracks")
  suspend fun getTrackCount(): Int

  @Query("SELECT * FROM gps_tracks ORDER BY startTime DESC")
  suspend fun getAllTracksSync(): List<GpsTrackEntity>
}
