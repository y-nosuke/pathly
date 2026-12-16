package com.pathly.domain.policy

import com.pathly.domain.place.PlaceMerged
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所をまとめた（[PlaceMerged]）ら、消える場所の立ち寄りを残る場所へ付け替える（→ adr/0037・docs/designs/domain-model.md の「ポリシー」）。
 *
 * 場所の行を消すのはポリシーの後なので、ここではまだ消える場所の立ち寄りを引ける。`stops.placeId` の外部キーは確認を遅らせた NO ACTION なので、
 * ここで付け替え忘れるとコミットのときに違反になって全部戻る。付け替えた経路は `StopsChanged` を出し、行きたいの見直しが続く。
 */
@Singleton
class RepointMergedPlaceStopsPolicy @Inject constructor(
  private val tracks: TrackRepository,
  private val stops: PlaceStopsQueries,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PlaceMerged

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val merged = event as PlaceMerged
    val trackIds = stops.loadTracksWithStopsAt(merged.placeId)
    if (trackIds.isEmpty()) return
    var moved = 0
    for (track in scope.loadAll(tracks, trackIds)) {
      val repointed = track.repointPlace(merged.placeId, merged.into)
      if (repointed.isEmpty()) continue
      scope.save(tracks, track)
      moved += repointed.size
    }
    logger.i("Repointed $moved stops from merged place ${merged.placeId.value} to ${merged.into.value}")
  }

  private companion object {
    val logger = Logger("RepointMergedPlaceStopsPolicy")
  }
}
