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

  override suspend fun add(trackId: Uuid, sources: List<PhotoSource>): PhotoAddCount {
    sources.forEach { put(Photo(Uuid.random(), trackId, it.stopId, it.takenAt)) }
    return PhotoAddCount(sources.size)
  }

  override suspend fun ofStops(stopIds: Collection<Uuid>): List<Photo> = photos.value.filter { it.stopId in stopIds }

  override suspend fun setStop(ids: List<Uuid>, stopId: Uuid?) {
    photos.value = photos.value.map { if (it.id in ids) it.copy(stopId = stopId) else it }
  }

  override suspend fun remove(ids: List<Uuid>) {
    photos.value = photos.value.filterNot { it.id in ids }
    deleteImages(ids)
  }

  override suspend fun idsOfTrack(trackId: Uuid): List<Uuid> = photos.value.filter { it.trackId == trackId }.map { it.id }

  override suspend fun deleteImages(ids: List<Uuid>) {
    deletedImages += ids
  }

  override fun imagePath(id: Uuid): String? = null
}
