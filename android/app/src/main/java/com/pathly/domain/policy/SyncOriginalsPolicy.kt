package com.pathly.domain.policy

import com.pathly.domain.photo.OriginalLedger
import com.pathly.domain.photo.SyncOriginal
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.PhotosAdded
import com.pathly.domain.track.PhotosRemoved
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 写真を足した（[PhotosAdded]）・外した（[PhotosRemoved]）ら、原本の同期をアウトボックスに積む（→ docs/specs/photos.md の「送る」「消す」）。
 * 何をするかは、処理するときの状態で決まる（同じ原本を足し直した・ほかの経路が使っている場合があるため）。
 */
@Singleton
class SyncOriginalsPolicy @Inject constructor(
  private val originals: OriginalLedger,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PhotosAdded || event is PhotosRemoved

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val hashes = when (event) {
      is PhotosAdded -> {
        originals.register(event.photos)
        event.photos.map { it.contentHash }
      }

      is PhotosRemoved -> event.contentHashes

      else -> return
    }
    hashes.forEach { scope.defer(SyncOriginal(it)) }
  }
}
