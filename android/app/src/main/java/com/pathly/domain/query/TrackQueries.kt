package com.pathly.domain.query

import com.pathly.domain.model.GeoBounds
import com.pathly.domain.model.GpsPoint
import com.pathly.domain.model.GpsTrack
import kotlinx.coroutines.flow.Flow

/**
 * 経路の読み出し（実装は data）。集約は通さない（→ docs/designs/domain-model.md の「読み出しの流れ」）。
 * 経路を書くのは経路の集約とそのアプリケーションサービス（`TrackEditUseCase`・`RecordingUseCase`・`StopEditUseCase`）、
 * 起動時の作り直しは `TrackMaintenanceUseCase`。
 */
interface TrackQueries {
  /** 履歴一覧。点は読まない（点の数は集計、距離は焼き込んだ値）。 */
  fun getAllTracks(): Flow<List<GpsTrack>>

  /** 記録中の経路（点つき）。記録していなければ null。 */
  fun getActiveTrackRealtime(): Flow<GpsTrack?>

  /** 経路を点つきで 1 回読む。終えた経路は保存済みの補正点を使う。無ければ null。 */
  suspend fun getTrackById(trackId: Long): GpsTrack?

  /** 記録中の経路を点つきで 1 回読む。無ければ null。 */
  suspend fun getActiveTrack(): GpsTrack?

  /**
   * 地図の範囲に入る完了済み経路の ID（記録の点か、立ち寄った場所が範囲に入るもの）。
   * 記録画面の「経路」で使う（docs/specs/screens.md）。
   */
  suspend fun getFinishedTrackIdsInBounds(bounds: GeoBounds): Set<Long>

  /**
   * 地図に描く補正後の点列（欠落で分けた区間ごと）。保存済みの補正点だけを読み、生の点は読まない。
   * 保存済みが無い古い経路だけ、生の点から計算する。経路が無ければ null。
   */
  suspend fun getDisplaySegments(trackId: Long): List<List<GpsPoint>>?

  // ---- 起動時の作り直し（`TrackMaintenanceUseCase`）が対象を引く ----

  /** 記録を終えた経路の id。 */
  suspend fun finishedTrackIds(): List<Long>

  /** 記録を終えた経路のうち、総移動距離がまだ無いもの（v11 より前に記録したもの）の id。 */
  suspend fun finishedTrackIdsWithoutDistance(): List<Long>

  /** 記録中の経路があるか（中断して残った経路も記録中）。 */
  suspend fun hasActiveTrack(): Boolean
}
