package com.pathly.domain.photo

import com.pathly.domain.track.OriginalState
import com.pathly.domain.track.Photo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlin.uuid.Uuid

/** 写真の置き場の偽物。画像は持たず、消した画像の id を [deletedImages] に控える。 */
class FakePhotoStore : PhotoStore {
  private val photos = MutableStateFlow<List<Photo>>(emptyList())
  val deletedImages = mutableListOf<Uuid>()

  fun put(vararg added: Photo) {
    photos.value = photos.value + added
  }

  override fun observeOfTrack(trackId: Uuid): Flow<List<Photo>> = photos.map { all -> all.filter { it.trackId == trackId }.sortedBy { it.takenAt } }

  /** 中身の代わりに URI をハッシュにする。 */
  override suspend fun stage(trackId: Uuid, sources: List<PhotoSource>, current: List<Photo>): StagedPhotos {
    val known = current.associateBy { it.contentHash }
    return StagedPhotos(
      added = sources.filterNot { it.uri in known }.map { Photo(Uuid.random(), trackId, it.stopId, it.takenAt, it.uri) },
      alreadyAdded = sources.filter { it.stopId != null }.mapNotNull { known[it.uri]?.id },
    )
  }

  override suspend fun contentHash(uri: String): String = uri.substringBefore('#')

  override suspend fun promote(id: Uuid): Boolean = false

  val discardedDrafts = mutableListOf<Uuid>()

  var uploadRequests = 0

  override fun observePendingOriginalCount(): Flow<Int> = photos.map { all -> all.count { it.original == OriginalState.PENDING } }

  override fun requestUpload() {
    uploadRequests++
  }

  override fun discardDrafts(ids: Collection<Uuid>) {
    discardedDrafts += ids
  }

  override suspend fun deleteImages(ids: List<Uuid>) {
    deletedImages += ids
  }

  override fun imagePath(id: Uuid): String? = null
}
