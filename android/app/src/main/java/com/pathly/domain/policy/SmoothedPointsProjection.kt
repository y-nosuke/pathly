package com.pathly.domain.policy

import com.pathly.domain.recording.PointsRecorded
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 補正の点が確定した（[PointsRecorded]）ら、`smoothed_points` に書き足す（投影 → docs/designs/domain-model.md の「ポリシー」）。
 * 記録中の集約が決めた点をそのまま書くだけで、判断はしない。
 */
@Singleton
class SmoothedPointsProjection @Inject constructor(private val points: RecordedPoints) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PointsRecorded

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val recorded = event as PointsRecorded
    points.appendSmoothed(recorded.trackId, recorded.firstSeq, recorded.points)
  }
}
