package com.pathly.domain.usecase

import com.pathly.domain.repository.PlanRepository
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 経路を直す手順（名前・お気に入り・消す）。どれも Unit of Work の中で経路の集約を読む → メソッドを呼ぶ → 保存する（消す）。
 */
@Singleton
class TrackEditUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val planRepository: PlanRepository,
  private val clock: Clock,
) {

  private val logger = Logger("TrackEditUseCase")

  /** 経路名を変える（空白だけなら未命名に戻す）。 */
  suspend fun rename(trackId: Long, name: String?) {
    edit(trackId) { it.rename(name, clock.instant()) }
    logger.i("Renamed track $trackId")
  }

  /** お気に入りを付け外しする。 */
  suspend fun setFavorite(trackId: Long, favorite: Boolean) {
    edit(trackId) { it.changeFavorite(favorite, clock.instant()) }
    logger.i("Set favorite=$favorite for track $trackId")
  }

  /**
   * 経路を消す（立ち寄り・点も一緒に消える）。その経路の立ち寄りで終わった行きたいは、`TrackDeleted` を受けたポリシーが戻す。
   *
   * 結び付いた計画の状態の求め直しは、#366 で `TrackDeleted` のポリシーにするまで、ここで消す前に計画を引いて、消した後に行う（つなぎ）。
   */
  suspend fun delete(trackId: Long) {
    val planId = planRepository.planIdOfTrack(trackId)
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      track.delete()
      delete(tracks, track)
    }
    logger.i("Deleted track $trackId")
    planId?.let { planRepository.recomputeAfterTrackDeleted(it) }
  }

  private suspend fun edit(trackId: Long, change: (Track) -> Unit) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      change(track)
      save(tracks, track)
    }
  }
}
