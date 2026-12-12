package com.pathly.domain.policy

import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.TrackDeleted
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 経路を消した（[TrackDeleted]）ら、その経路の記録中の集約も消す（中断したまま残った経路を消したとき）。
 * `recordings.trackId` の外部キーは確認を遅らせた NO ACTION なので、消し忘れはコミットで違反になる。
 */
@Singleton
class DiscardDeletedTrackRecordingPolicy @Inject constructor(private val recordings: RecordingRepository) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is TrackDeleted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val deleted = event as TrackDeleted
    val recording = scope.load(recordings, deleted.trackId) ?: return
    scope.delete(recordings, recording)
  }
}
