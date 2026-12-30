package com.pathly.data.repository

import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.gateway.OriginalUploads
import com.pathly.domain.photo.OriginalState
import com.pathly.domain.photo.Photo
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.photo.StagedPhotos
import com.pathly.domain.shared.newUuid
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [PhotoStore] の実装（情報は Room の `track_photos`、画像は [PhotoFiles]）。 */
@Singleton
class RoomPhotoStore @Inject constructor(
  private val dao: TrackPhotoDao,
  private val files: PhotoFiles,
  private val uploads: OriginalUploads,
) : PhotoStore {

  private val logger = Logger("RoomPhotoStore")

  override fun observeOfTrack(trackId: Uuid): Flow<List<Photo>> = dao.observeByTrack(trackId).map { rows -> rows.map { it.toPhoto() } }

  override suspend fun ofStops(stopIds: Collection<Uuid>): List<Photo> = dao.ofStops(stopIds).map { it.toPhoto() }

  override suspend fun setStop(ids: List<Uuid>, stopId: Uuid?) = dao.setStop(ids, stopId)

  override suspend fun ofTrack(trackId: Uuid): List<Photo> = dao.ofTrack(trackId).map { it.toPhoto() }

  // この起動で最初に下書きを作る前に、前の起動の残りを消す。
  private val staleDrafts by lazy { files.clearDrafts() }

  override suspend fun stage(trackId: Uuid, sources: List<PhotoSource>, current: List<Photo>): StagedPhotos = withContext(Dispatchers.IO) {
    staleDrafts
    val known = current.associateByTo(HashMap()) { it.contentHash }
    val currentIds = current.mapTo(HashSet()) { it.id }
    val added = mutableListOf<Photo>()
    val alreadyAdded = mutableListOf<Uuid>()
    var failed = 0
    for (source in sources) {
      try {
        val hash = files.contentHash(source.uri)
        val existing = known[hash]
        if (existing != null) {
          // 追加済みの写真を立ち寄りの行から選んだときは、指定だけを付ける。
          if (source.stopId != null && existing.id in currentIds) alreadyAdded += existing.id
          continue
        }
        val photo = Photo(newUuid(), trackId, source.stopId, source.takenAt, hash)
        files.writeDraft(photo.id, source.uri)
        copyOriginal(photo.id, source.uri)
        added += photo
        known[hash] = photo
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // URI はファイル名を含みうる（撮影の日時や場所が分かる）ので、ログに出さない。
        logger.w("Failed to add a photo to track $trackId: ${e.javaClass.simpleName}")
        failed++
      }
    }
    StagedPhotos(added, alreadyAdded, failed)
  }

  /** 原本を写せなくても（空き容量など）、写真は足す。その写真の原本は送られない。 */
  private fun copyOriginal(id: Uuid, uri: String) {
    try {
      files.writeDraftOriginal(id, uri)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      logger.w("Failed to copy an original: ${e.javaClass.simpleName}")
    }
  }

  override fun observePendingOriginalCount(): Flow<Int> = dao.observePendingOriginalCount()

  override fun requestUpload() = uploads.schedule()

  override suspend fun insert(photos: List<Photo>) {
    for (photo in photos) {
      // 画像を先に置く（行だけがあって画像の無い状態を作らない）。
      val state = if (files.promote(photo.id)) OriginalState.PENDING else OriginalState.NONE
      val row = TrackPhotoEntity(photo.id, photo.trackId, photo.stopId, Date.from(photo.takenAt), photo.contentHash, state.name)
      if (!dao.insertIfTrackExists(row)) files.delete(photo.id)
    }
  }

  override suspend fun contentHash(uri: String): String? = withContext(Dispatchers.IO) {
    try {
      files.contentHash(uri)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      logger.w("Failed to read a photo: ${e.javaClass.simpleName}")
      null
    }
  }

  override fun discardDrafts(ids: Collection<Uuid>) {
    ids.forEach { files.deleteDraft(it) }
  }

  override suspend fun delete(ids: List<Uuid>) = dao.delete(ids)

  override suspend fun idsOfTrack(trackId: Uuid): List<Uuid> = dao.idsByTrack(trackId)

  override suspend fun deleteImages(ids: List<Uuid>) = withContext(Dispatchers.IO) {
    ids.forEach { files.delete(it) }
  }

  override fun imagePath(id: Uuid): String? = listOf(files.file(id), files.draftFile(id)).firstOrNull { it.isFile }?.path

  private fun TrackPhotoEntity.toPhoto() = Photo(id, trackId, stopId, takenAt.toInstant(), contentHash, OriginalState.valueOf(originalState))
}
