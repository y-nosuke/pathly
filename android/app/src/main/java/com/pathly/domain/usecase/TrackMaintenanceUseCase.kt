package com.pathly.domain.usecase

import com.pathly.domain.query.TrackQueries
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.TrackSmoother
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 起動時に、終えた経路の焼き込んだ値を作り直す（`PathlyApplication` が呼ぶ）。どちらも何度やっても同じ結果になり、
 * 途中で落ちても次の起動でやり直せばよい。
 *
 * 経路 1 本ごとに Unit of Work を 1 回通す（ロックを長く持たない）。点を読んで補正し直すのは Unit of Work の外で行う。
 * 終えた経路の点は書き換わらないので、外で読んでも食い違わない。
 */
@Singleton
class TrackMaintenanceUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val trackQueries: TrackQueries,
  private val points: RecordedPoints,
) {
  private val logger = Logger("TrackMaintenanceUseCase")

  /** 総移動距離がまだ無い、終えた経路（v11 より前に記録したもの）を埋める。対象が無ければ何もしない。 */
  suspend fun backfillMissingDistances() {
    try {
      val ids = trackQueries.loadFinishedTrackIdsWithoutDistance()
      if (ids.isEmpty()) return
      logger.i("Backfilling total distance for ${ids.size} tracks")
      for (id in ids.map(::TrackId)) {
        val smoothed = points.smoothedAfter(id, after = null).ifEmpty { TrackSmoother.smooth(points.raw(id)) }
        val meters = TrackSmoother.totalDistanceMeters(smoothed)
        unitOfWork.run {
          val track = load(tracks, id) ?: return@run
          track.bakeDistance(meters)
          save(tracks, track)
        }
      }
      logger.i("Backfilled total distance for ${ids.size} tracks")
    } catch (e: Exception) {
      logger.e("backfillMissingDistances failed", e)
    }
  }

  /**
   * 終えた経路の補正の点を、今の世代の補正で生の点から作り直す（→ adr/0022・adr/0096）。**やり切れたら true**（false なら次の起動でやり直す）。
   *
   * 記録中の補正は書き足すだけで、終えた経路の点は自分では変わらないので、補正を変える前に記録した経路は古い補正のまま残る。
   *
   * 立ち寄りは検出し直さない。手で足した・付け替えた・メモを書いたものを壊すため（やり直したいときは経路詳細の再解析から → adr/0012）。
   * 総移動距離の焼き直しと補正の点の差し替えは、同じ Unit of Work で行う（[com.pathly.domain.track.Track.resmooth]）。
   */
  suspend fun resmoothFinishedTracks(): Boolean = try {
    var repaired = 0
    for (id in trackQueries.loadFinishedTrackIds().map(::TrackId)) {
      val raw = points.raw(id)
      // 生の点が足りない（保存済みと食い違う）ときは触らない。消して 0 行にする方が悪い。
      if (raw.size < 2) continue
      val smoothed = TrackSmoother.smooth(raw)
      val done = unitOfWork.run {
        val track = load(tracks, id) ?: return@run false
        track.resmooth(smoothed)
        save(tracks, track)
        true
      }
      if (done) repaired++
    }
    logger.i("Re-smoothed $repaired tracks")
    // 記録中の経路には触っていないが、終えるときに今の補正で作り直されるので、次の起動でやり直さなくてよい。
    true
  } catch (e: Exception) {
    logger.e("resmoothFinishedTracks failed", e)
    false
  }
}
