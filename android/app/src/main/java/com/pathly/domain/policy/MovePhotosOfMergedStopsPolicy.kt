package com.pathly.domain.policy

import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.StopsMerged
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄りをまとめた（[StopsMerged]）ら、消える立ち寄りを指定していた写真を、残る立ち寄りへ指し直す（→ docs/specs/photos.md）。
 * 写真は集約ではないので、取り消しで戻す手順もここで控える。
 */
@Singleton
class MovePhotosOfMergedStopsPolicy @Inject constructor(
  private val photos: PhotoStore,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopsMerged

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val merged = event as StopsMerged
    val moved = photos.ofStops(merged.absorbedIds.map { it.value })
    if (moved.isEmpty()) return
    photos.setStop(moved.map { it.id }, merged.survivorId.value)
    scope.onUndo {
      // まとめた後に本人が指定を変えた写真は、戻さない。
      val untouched = photos.ofStops(listOf(merged.survivorId.value)).mapTo(HashSet()) { it.id }
      moved.filter { it.id in untouched }.groupBy { it.stopId }.forEach { (stopId, ofStop) -> photos.setStop(ofStop.map { it.id }, stopId) }
    }
  }
}
