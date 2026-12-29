package com.pathly.data.repository

import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.photo.Photo
import com.pathly.domain.photo.PhotoAddCount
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

  override fun observeOfTrack(trackId: Uuid): Flow<List<Photo>> = dao.observeByTrack(trackId).map { rows -> rows.map { it.toPhoto() } }

  override suspend fun ofStops(stopIds: Collection<Uuid>): List<Photo> = dao.ofStops(stopIds).map { it.toPhoto() }

  override suspend fun setStop(ids: List<Uuid>, stopId: Uuid?) = dao.setStop(ids, stopId)

  override suspend fun add(trackId: Uuid, sources: List<PhotoSource>): PhotoAddCount = withContext(Dispatchers.IO) {
    val results = sources.map { addOne(trackId, it) }
    PhotoAddCount(added = results.count { it == true }, failed = results.count { it == null })
  }

  /** 足せたら true、足すものが無ければ（追加済み・経路が無い）false、失敗は null。 */
  private suspend fun addOne(trackId: Uuid, source: PhotoSource): Boolean? {
    val id = newUuid()
    var kept = false
    try {
      val hash = files.contentHash(source.uri)
      val existing = dao.find(trackId, hash)
      if (existing != null) {
        // 追加済みの写真を立ち寄りの行から選んだときは、指定だけを付ける。
        if (source.stopId != null) dao.setStop(listOf(existing.id), source.stopId)
        return false
      }
      // 画像を先に置く（行だけがあって画像の無い状態を作らない）。
      files.write(id, source.uri)
      // 行を入れた直後に取り消されて、画像だけを消さないようにする。
      withContext(NonCancellable) {
        kept = dao.insertIfTrackExists(TrackPhotoEntity(id, trackId, source.stopId, Date.from(source.takenAt), hash))
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // URI はファイル名を含みうる（撮影の日時や場所が分かる）ので、ログに出さない。
      logger.w("Failed to add a photo to track $trackId: ${e.javaClass.simpleName}")
      return null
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

  private fun TrackPhotoEntity.toPhoto() = Photo(id, trackId, stopId, takenAt.toInstant())
}
