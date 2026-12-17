package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.StopEntity
import kotlin.uuid.Uuid

/**
 * 経路の集約（`com.pathly.domain.track.Track`）を丸ごと読み書きするための問い合わせ（→ `RoomTrackRepository`）。
 * 読むのは経路の id の一覧でまとめて、書くのは変わった行だけ。
 */
@Dao
interface TrackAggregateDao {

  // ---- 読む ----

  @Query("SELECT * FROM gps_tracks WHERE id IN (:trackIds)")
  suspend fun tracks(trackIds: List<Uuid>): List<GpsTrackEntity>

  @Query("SELECT * FROM stops WHERE trackId IN (:trackIds)")
  suspend fun stops(trackIds: List<Uuid>): List<StopEntity>

  // ---- 書く（経路） ----

  /** 経路を入れる（id が 0 なら振る。取り消しで戻すときは元の id のまま入れる）。 */
  @Insert
  suspend fun insertTrack(track: GpsTrackEntity)

  @Update
  suspend fun updateTrack(track: GpsTrackEntity)

  /** 経路を消す（立ち寄り・点・補正の点・計画との結び付きは CASCADE で一緒に消える）。 */
  @Query("DELETE FROM gps_tracks WHERE id = :trackId")
  suspend fun deleteTrack(trackId: Uuid)

  // ---- 書く（立ち寄り） ----

  @Insert
  suspend fun insertStops(stops: List<StopEntity>)

  @Update
  suspend fun updateStops(stops: List<StopEntity>)

  @Query("DELETE FROM stops WHERE id IN (:stopIds)")
  suspend fun deleteStops(stopIds: List<Uuid>)
}
