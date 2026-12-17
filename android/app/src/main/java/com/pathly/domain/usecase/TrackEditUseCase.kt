package com.pathly.domain.usecase

import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 経路を直す手順（名前・お気に入り・消す）。どれも Unit of Work の中で経路の集約を読む → メソッドを呼ぶ → 保存する（消す）。
 */
@Singleton
class TrackEditUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val clock: Clock,
) {

  private val logger = Logger("TrackEditUseCase")

  /** 経路名を変える（空白だけなら未命名に戻す）。 */
  suspend fun rename(trackId: Uuid, name: String?) {
    edit(trackId) { it.rename(name, clock.instant()) }
    logger.i("Renamed track $trackId")
  }

  /** お気に入りを付け外しする。 */
  suspend fun setFavorite(trackId: Uuid, favorite: Boolean) {
    edit(trackId) { it.changeFavorite(favorite, clock.instant()) }
    logger.i("Set favorite=$favorite for track $trackId")
  }

  /**
   * 経路を消す（立ち寄り・点も一緒に消える）。`TrackDeleted` を受けたポリシーが、同じトランザクションで、その経路の立ち寄りで終わった行きたいを戻し、
   * 結び付いていた計画から結び付きを外して状態を求め直す。
   */
  suspend fun delete(trackId: Uuid) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      track.delete()
      delete(tracks, track)
    }
    logger.i("Deleted track $trackId")
  }

  private suspend fun edit(trackId: Uuid, change: (Track) -> Unit) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      change(track)
      save(tracks, track)
    }
  }
}
