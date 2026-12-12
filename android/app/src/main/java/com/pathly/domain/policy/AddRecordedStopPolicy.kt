package com.pathly.domain.policy

import com.pathly.domain.recording.StopEnded
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.TrackRepository
import com.pathly.domain.usecase.StopPlaces
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録中の立ち寄りが確定した（[StopEnded]）ら、経路の集約に立ち寄りを足す。足した立ち寄りは `StopsChanged` を出し、行きたいの見直しが続く。
 * 滞在中に場所を確保していなければ、ここで確保する（場所の確保は、まだ今の道 [StopPlaces]。#395）。
 */
@Singleton
class AddRecordedStopPolicy @Inject constructor(
  private val tracks: TrackRepository,
  private val stopPlaces: StopPlaces,
  private val clock: Clock,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopEnded

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val ended = event as StopEnded
    val track = scope.load(tracks, ended.trackId)
    if (track == null) {
      logger.w("Track ${ended.trackId.value} is gone; dropped a recorded stop")
      return
    }
    val placeId = ended.placeId ?: stopPlaces.placeForDetectedStay(ended.center)
    track.addStop(placeId, ended.period, ended.note, clock.instant())
    scope.save(tracks, track)
  }

  private companion object {
    val logger = Logger("AddRecordedStopPolicy")
  }
}
