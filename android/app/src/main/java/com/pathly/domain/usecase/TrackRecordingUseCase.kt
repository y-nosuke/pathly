package com.pathly.domain.usecase

import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import java.time.Clock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録の経路を始める・終える・総移動距離を焼き込む手順（`gps_tracks` を書くのは経路の集約の Repository だけ → [TrackRepository]）。
 *
 * 記録サービスの「確定してから閉じる」順（→ adr/0021）は呼び出し側が守る。記録の集約に移すのは #368。
 */
@Singleton
class TrackRecordingUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val clock: Clock,
) {

  /** 新しい経路で記録を始め、その id を返す。 */
  suspend fun start(): Long = unitOfWork.run { save(tracks, Track.start(clock.instant())).value }

  /** 記録を終える（もう終えていれば何もしない）。 */
  suspend fun finish(trackId: Long, endTime: Date) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      track.finish(endTime.toInstant(), clock.instant())
      save(tracks, track)
    }
  }

  /** 総移動距離を焼き込む（記録の確定・起動時の埋め直し・補正の点の作り直し）。 */
  suspend fun bakeDistance(trackId: Long, meters: Double) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      track.bakeDistance(meters)
      save(tracks, track)
    }
  }
}
