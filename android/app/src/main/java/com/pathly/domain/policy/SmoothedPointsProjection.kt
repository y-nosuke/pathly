package com.pathly.domain.policy

import com.pathly.domain.recording.PointsRecorded
import com.pathly.domain.recording.PointsSmoothed
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.TrackResmoothed
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 補正の点を `smoothed_points` に書く（投影 → docs/designs/domain-model.md の「ポリシー」）。記録中の点が確定した（[PointsRecorded]）ら書き足し、
 * 記録を終えて全体を平滑化した（[PointsSmoothed]）・終えた経路の補正の点を作り直した（[TrackResmoothed]）ら丸ごと差し替える。集約が決めた点をそのまま書くだけで、判断はしない。
 */
@Singleton
class SmoothedPointsProjection @Inject constructor(private val points: RecordedPoints) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PointsRecorded || event is PointsSmoothed || event is TrackResmoothed

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    when (event) {
      is PointsRecorded -> points.appendSmoothed(event.trackId, event.firstSeq, event.points)
      is PointsSmoothed -> points.replaceSmoothed(event.trackId, event.points)
      is TrackResmoothed -> points.replaceSmoothed(event.trackId, event.points)
    }
  }
}
