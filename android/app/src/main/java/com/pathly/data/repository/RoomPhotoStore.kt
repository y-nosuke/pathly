package com.pathly.data.repository

import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.photo.Photo
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.shared.newUuid
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
) : PhotoStore {

  private val logger = Logger("RoomPhotoStore")

  override fun observeOfTrack(trackId: Uuid): Flow<List<Photo>> = dao.observeByTrack(trackId).map { rows ->
    rows.map { Photo(it.id, it.trackId, it.takenAt.toInstant(), it.fileName) }
  }

  override suspend fun add(trackId: Uuid, sources: List<PhotoSource>): Int = withContext(Dispatchers.IO) {
    sources.count { addOne(trackId, it) }
  }

  private suspend fun addOne(trackId: Uuid, source: PhotoSource): Boolean {
    val takenAt = Date.from(source.takenAt)
    val existing = dao.find(trackId, source.fileName, takenAt)
    // 情報だけがあって画像が無い写真（書き出しを読み込んだ後など）は、同じ原本から画像を作り直す。
    if (existing != null && files.file(existing.id).isFile) return false
    val id = existing?.id ?: newUuid()
    var kept = false
    try {
      // 画像を先に置く（行だけがあって画像の無い状態を作らない）。
      files.write(id, source.uri)
      // 行を入れた直後に取り消されて、画像だけを消さないようにする。
      withContext(NonCancellable) {
        kept = existing != null || dao.insertIfTrackExists(TrackPhotoEntity(id, trackId, takenAt, source.fileName))
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // ファイル名は撮影の日時や場所を含みうるので、ログに出さない。
      logger.w("Failed to add a photo to track $trackId", e)
    } finally {
      if (!kept) files.delete(id)
    }
    return kept
  }

  override suspend fun remove(ids: List<Uuid>) = withContext(NonCancellable) {
    dao.delete(ids)
    deleteImages(ids)
  }

  override suspend fun idsOfTrack(trackId: Uuid): List<Uuid> = dao.idsByTrack(trackId)

  override suspend fun deleteImages(ids: List<Uuid>) = withContext(Dispatchers.IO) {
    ids.forEach { files.delete(it) }
  }

  override fun imagePath(id: Uuid): String? = files.file(id).takeIf { it.isFile }?.path
}
