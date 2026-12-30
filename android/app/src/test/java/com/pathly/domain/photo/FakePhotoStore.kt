package com.pathly.domain.photo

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

  override suspend fun ofTrack(trackId: Uuid): List<Photo> = photos.value.filter { it.trackId == trackId }.sortedBy { it.takenAt }

  /** 中身の代わりに URI をハッシュにする。 */
  override suspend fun stage(trackId: Uuid, sources: List<PhotoSource>, current: List<Photo>): StagedPhotos {
    val known = current.associateBy { it.contentHash }
    return StagedPhotos(
      added = sources.filterNot { it.uri in known }.map { Photo(Uuid.random(), trackId, it.stopId, it.takenAt, it.uri) },
      alreadyAdded = sources.filter { it.stopId != null }.mapNotNull { known[it.uri]?.id },
    )
  }

  override suspend fun insert(photos: List<Photo>) = photos.forEach { put(it) }

  override suspend fun contentHash(uri: String): String = uri.substringBefore('#')

  val discardedDrafts = mutableListOf<Uuid>()

  var uploadRequests = 0

  override fun observePendingOriginalCount(): Flow<Int> = photos.map { all -> all.count { it.original == OriginalState.PENDING } }

  override fun requestUpload() {
    uploadRequests++
  }

  override fun discardDrafts(ids: Collection<Uuid>) {
    discardedDrafts += ids
  }

  override suspend fun ofStops(stopIds: Collection<Uuid>): List<Photo> = photos.value.filter { it.stopId in stopIds }

  override suspend fun setStop(ids: List<Uuid>, stopId: Uuid?) {
    photos.value = photos.value.map { if (it.id in ids) it.copy(stopId = stopId) else it }
  }

  override suspend fun delete(ids: List<Uuid>) {
    photos.value = photos.value.filterNot { it.id in ids }
  }

  override suspend fun idsOfTrack(trackId: Uuid): List<Uuid> = photos.value.filter { it.trackId == trackId }.map { it.id }

  override suspend fun deleteImages(ids: List<Uuid>) {
    deletedImages += ids
  }

  override fun imagePath(id: Uuid): String? = null
}
