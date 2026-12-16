package com.pathly.domain.policy

import com.pathly.domain.place.PlaceMerged
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所をまとめた（[PlaceMerged]）ら、消える場所を使っている記録中の立ち寄り中を、残る場所に差し替える
 * （消えた id で立ち寄りを作らない）。`recordings` の場所の外部キーは確認を遅らせた NO ACTION なので、差し替え忘れはコミットで違反になる。
 * 取り消すと、Unit of Work の控えで記録中の集約も前の姿に戻る。
 */
@Singleton
class RepointMergedPlaceRecordingPolicy @Inject constructor(
  private val recordings: RecordingRepository,
  private val queries: RecordingQueries,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PlaceMerged

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val merged = event as PlaceMerged
    val trackIds = queries.loadRecordingsHolding(merged.placeId)
    if (trackIds.isEmpty()) return
    for (recording in scope.loadAll(recordings, trackIds)) {
      if (recording.repointPlace(merged.placeId, merged.into)) scope.save(recordings, recording)
    }
  }
}
