package com.pathly.domain.policy

import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.recording.StopStarted
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 検出の立ち寄り中を初めて見せる（[StopStarted]）なら、その滞在の場所を確保し、記録中の集約に覚えさせる
 * （1 つの滞在に 1 回 → adr/0023。場所の確保 → [PlaceAllocation]。名前の解決はコミットの後 → `RecordingUseCase`）。
 */
@Singleton
class AllocateStayPlacePolicy @Inject constructor(
  private val recordings: RecordingRepository,
  private val allocation: PlaceAllocation,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopStarted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val started = event as StopStarted
    val recording = scope.load(recordings, started.trackId) ?: return
    val placeId = allocation.forDetectedStay(scope, started.center).placeId
    recording.assignStayPlace(started.arrival, placeId)
    scope.save(recordings, recording)
  }
}
