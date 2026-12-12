package com.pathly.domain.policy

import com.pathly.domain.recording.RecordingFinished
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.TrackRepository
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録を終えた（[RecordingFinished]）ら、総移動距離を焼き込み、経路を閉じる（→ adr/0021）。
 *
 * 記録中の集約は、終える前に末尾の立ち寄りを確定して `StopEnded` を出している。イベントは先入れ先出しなので、
 * 立ち寄りを足し終えてから閉じる。どこかで失敗すれば全部戻り、経路は記録中のまま残る（次の起動で「再開する／完了にする」に出る）。
 */
@Singleton
class CloseFinishedTrackPolicy @Inject constructor(
  private val tracks: TrackRepository,
  private val clock: Clock,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is RecordingFinished

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val finished = event as RecordingFinished
    val track = scope.load(tracks, finished.trackId) ?: return
    track.bakeDistance(finished.totalDistanceMeters)
    track.finish(finished.endTime, clock.instant())
    scope.save(tracks, track)
  }
}
