package com.pathly.domain.policy

import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.recording.StopStarted
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.usecase.StopPlaces
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 検出の立ち寄り中を初めて見せる（[StopStarted]）なら、その滞在の場所を確保し、記録中の集約に覚えさせる
 * （1 つの滞在に 1 回 → adr/0023。名前の解決はコミットの後 → `RecordingUseCase`）。
 *
 * 場所の確保は、まだ今の道（[StopPlaces]。場所の集約に移すのは #395）。
 */
@Singleton
class AllocateStayPlacePolicy @Inject constructor(
  private val recordings: RecordingRepository,
  private val stopPlaces: StopPlaces,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopStarted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val started = event as StopStarted
    val recording = scope.load(recordings, started.trackId) ?: return
    val placeId = stopPlaces.placeForDetectedStay(started.center)
    recording.assignStayPlace(started.arrival, placeId)
    scope.save(recordings, recording)
  }
}
