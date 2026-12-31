package com.pathly.data.repository

import com.pathly.data.local.dao.OriginalDao
import com.pathly.data.local.dao.TrackPhotoDao
import com.pathly.data.local.entity.OriginalEntity
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.photo.OriginalLedger
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.photo.StagedPhotos
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.newUuid
import com.pathly.domain.track.OriginalState
import com.pathly.domain.track.Photo
import com.pathly.domain.track.PhotoArea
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
  private val originals: OriginalDao,
) : PhotoStore,
  OriginalLedger {

  private val logger = Logger("RoomPhotoStore")

  override fun observeOfTrack(trackId: Uuid): Flow<List<Photo>> = dao.observeByTrack(trackId).map { rows ->
    rows.map { row -> row.photo.toPhoto().copy(original = row.originalState?.let(OriginalState::valueOf) ?: OriginalState.NONE) }
  }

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
        val id = newUuid()
        var existing = known[hash]
        if (existing == null) {
          // ファイル全体が違っても、画像が同じなら同じ写真（写真選択ツールは位置情報を書き換えた写しを渡す）。
          files.writeDraft(id, source.uri)
          existing = known.values.firstOrNull { photo -> imagePath(photo.id)?.let { files.sameImage(id, it) } == true }
          if (existing != null) files.deleteDraft(id)
        }
        if (existing != null) {
          // 追加済みの写真を立ち寄りの行から選んだときは、指定だけを付ける。
          if (source.stopId != null && existing.id in currentIds) alreadyAdded += existing.id
          continue
        }
        // 撮影日時の分からない写真を立ち寄りの行から足したときは、その行の下に置く。
        val area = PhotoArea.AT_STOP.takeIf { source.takenAt == null && source.stopId != null }
        val photo = Photo(id, trackId, source.stopId, source.takenAt, hash, area = area)
        copyOriginal(photo.id, source.uri)
        added += photo.copy(location = files.draftLocation(photo.id))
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

  override fun observePendingOriginalCount(): Flow<Int> = originals.observePendingCount()

  override suspend fun promote(photo: Photo) = withContext(Dispatchers.IO) { files.promote(photo.id, photo.contentHash) }

  override suspend fun register(photos: List<Photo>) {
    for (photo in photos) {
      if (!files.originalFile(photo.contentHash).isFile) continue
      originals.insert(OriginalEntity(photo.contentHash, photo.takenAt?.let(Date::from), key = null, state = OriginalEntity.STATE_PENDING))
    }
  }

  override suspend fun imageHash(uri: String): String? = withContext(Dispatchers.IO) {
    try {
      files.imageHash(uri)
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

  override suspend fun deleteImages(ids: List<Uuid>) = withContext(Dispatchers.IO) {
    ids.forEach { files.delete(it) }
  }

  override fun imagePath(id: Uuid): String? = listOf(files.file(id), files.draftFile(id)).firstOrNull { it.isFile }?.path
}

internal fun TrackPhotoEntity.toPhoto() = Photo(id, trackId, stopId, takenAt?.toInstant(), contentHash, area = area?.let(PhotoArea::valueOf), position = position, beforePhotoId = beforePhotoId, location = location(latitude, longitude))

private fun location(latitude: Double?, longitude: Double?): Coordinate? = if (latitude != null && longitude != null) Coordinate(latitude, longitude) else null

internal fun Photo.toEntity() = TrackPhotoEntity(id, trackId, stopId, takenAt?.let(Date::from), contentHash, area = area?.name, position = position, beforePhotoId = beforePhotoId, latitude = location?.latitude, longitude = location?.longitude)
