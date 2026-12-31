package com.pathly.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.photo.StagedPhotos
import com.pathly.domain.track.OriginalState
import com.pathly.domain.track.PhotoArea
import com.pathly.domain.track.PhotoPlace
import com.pathly.domain.track.Track
import com.pathly.domain.usecase.TrackEdit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import kotlin.uuid.Uuid

/** 写真の画像の置き場（[RoomPhotoStore]）と、経路の集約の写真の保存を、本物の Room とファイルで通す。→ docs/specs/photos.md の「持ち方」 */
@RunWith(AndroidJUnit4::class)
class RoomPhotoStoreTest {

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit
  private lateinit var store: RoomPhotoStore
  private var trackId = Uuid.NIL
  private val original = File(context.cacheDir, "original.jpg")

  private val t0: Instant = Instant.parse("2026-05-01T00:00:00Z")

  @Before
  fun setup() = runBlocking {
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java).allowMainThreadQueries().build()
    kit = PlaceAggregateTestKit(database)
    store = kit.photos
    trackId = kit.unitOfWork.run {
      val track = Track.start(t0)
      save(kit.tracks, track)
    }.value
    writeOriginal(4000, 3000)
  }

  @After
  fun tearDown() = runBlocking {
    store.deleteImages(photos().map { it.id })
    PhotoFiles(context).deleteOriginalsExcept(emptySet())
    database.close()
    original.delete()
    redacted.delete()
    Unit
  }

  private fun writeOriginal(width: Int, height: Int) {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    original.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    bitmap.recycle()
    ExifInterface(original.path).apply {
      setAttribute(ExifInterface.TAG_GPS_LATITUDE, "35/1,0/1,0/1")
      setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
      setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "139/1,0/1,0/1")
      setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
      saveAttributes()
    }
  }

  private fun source(stopId: Uuid? = null) = PhotoSource(Uri.fromFile(original).toString(), t0, stopId)

  private suspend fun photos() = store.observeOfTrack(trackId).first()

  private fun imageCount() = File(context.filesDir, PhotoFiles.DIRECTORY).listFiles()?.count { it.isFile } ?: 0

  private fun size(path: String): Pair<Int, Int> {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, options)
    return options.outWidth to options.outHeight
  }

  /** 下書きを作って、そのまま保存する（経路詳細で足して［保存］を押した姿）。 */
  private suspend fun add(vararg sources: PhotoSource, track: Uuid = trackId): StagedPhotos {
    val current = store.observeOfTrack(track).first()
    val staged = store.stage(track, sources.toList(), current)
    if (staged.added.isNotEmpty()) kit.trackEdit.saveEdits(track, listOf(TrackEdit.AddPhotos(staged.added)))
    store.discardDrafts(staged.added.map { it.id })
    return staged
  }

  @Test
  fun add_keepsShrunkCopyWithoutLocation() = runBlocking {
    assertEquals(1, add(source()).added.size)

    val photo = photos().single()
    val path = requireNotNull(store.imagePath(photo.id))
    assertEquals(2048 to 1536, size(path))
    assertNull(ExifInterface(path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    assertEquals(t0, photo.takenAt)
    // 撮った場所は、写真の情報として持つ（地図に出すため）。
    val location = requireNotNull(photo.location)
    assertEquals(35.0, location.latitude, 0.001)
    assertEquals(139.0, location.longitude, 0.001)
  }

  @Test
  fun add_keepsOriginalWithLocationUntilSent() = runBlocking {
    add(source())

    val photo = photos().single()
    assertEquals(OriginalState.PENDING, photo.original)
    val copy = PhotoFiles(context).originalFile(photo.contentHash)
    assertArrayEquals(original.readBytes(), copy.readBytes())
    assertEquals(listOf(photo.contentHash), database.outboxDao().originalEvents().map { it.contentHash })
  }

  @Test
  fun removingPhoto_leavesOriginalForSync() = runBlocking {
    add(source())
    val photo = photos().single()
    database.outboxDao().removeOriginal(photo.contentHash)

    kit.trackEdit.saveEdits(trackId, listOf(TrackEdit.RemovePhoto(photo.id)))

    assertEquals(false, database.originalDao().isUsed(photo.contentHash))
    assertNotNull("控えは、ごみ箱に移すまで残る", database.originalDao().find(photo.contentHash))
    assertEquals(listOf(photo.contentHash), database.outboxDao().originalEvents().map { it.contentHash })
  }

  @Test
  fun deletingTrack_queuesOriginalForSync() = runBlocking {
    add(source())
    val hash = photos().single().contentHash
    database.outboxDao().removeOriginal(hash)

    kit.trackEdit.delete(trackId)

    assertEquals(listOf(hash), database.outboxDao().originalEvents().map { it.contentHash })
  }

  @Test
  fun startup_queuesUnsentAndUnusedOriginals() = runBlocking {
    add(source())
    val hash = photos().single().contentHash
    database.outboxDao().removeOriginal(hash)
    database.originalDao().setSent(hash, "k.jpg")

    kit.outbox.reconcile()
    assertEquals("送り済みで使っているものは積まない", 0, database.outboxDao().originalEvents().size)

    kit.trackEdit.saveEdits(trackId, listOf(TrackEdit.RemovePhoto(photos().single().id)))
    database.outboxDao().removeOriginal(hash)
    kit.outbox.reconcile()

    assertEquals(listOf(hash), database.outboxDao().originalEvents().map { it.contentHash })
  }

  @Test
  fun unknownTime_isStoredWithItsPlace() = runBlocking {
    val stopId = Uuid.random()
    add(PhotoSource(Uri.fromFile(original).toString(), takenAt = null, stopId = stopId))

    val added = photos().single()
    assertNull(added.takenAt)
    assertEquals(PhotoPlace(PhotoArea.AT_STOP, stopId), added.place)
    assertNull(database.originalDao().find(added.contentHash)?.takenAt)

    kit.trackEdit.saveEdits(trackId, listOf(TrackEdit.MovePhotos(listOf(added.id), PhotoPlace(PhotoArea.AFTER_END))))

    assertEquals(PhotoPlace(PhotoArea.AFTER_END), photos().single().place)

    val anchor = Uuid.random()
    kit.trackEdit.saveEdits(trackId, listOf(TrackEdit.MovePhotos(listOf(added.id), PhotoPlace(PhotoArea.BEFORE_START), beforePhotoId = anchor, order = listOf(added.id))))

    assertEquals(anchor, photos().single().beforePhotoId)
  }

  @Test
  fun add_doesNotEnlargeSmallPhoto() = runBlocking {
    writeOriginal(800, 600)

    add(source())

    assertEquals(800 to 600, size(requireNotNull(store.imagePath(photos().single().id))))
  }

  @Test
  fun stage_keepsImageInDraftUntilSaved() = runBlocking {
    val staged = store.stage(trackId, listOf(source()), emptyList()).added.single()

    assertEquals("保存するまで経路には入らない", emptyList<Any>(), photos())
    val draftPath = requireNotNull(store.imagePath(staged.id))
    assertEquals("draft", File(draftPath).parentFile?.name)

    store.discardDrafts(listOf(staged.id))

    assertNull(store.imagePath(staged.id))
  }

  @Test
  fun add_skipsSamePhotoAndUnreadablePhoto() = runBlocking {
    val before = imageCount()
    val unreadable = PhotoSource(Uri.fromFile(File(context.cacheDir, "none.jpg")).toString(), t0)
    val staged = add(source(), source(), unreadable)
    assertEquals(1 to 1, staged.added.size to staged.failed)

    assertEquals(1, photos().size)
    assertEquals("画像が余分に残らない", before + 1, imageCount())
  }

  // 写真選択ツールが渡す写し: 画像は同じで、位置情報だけ書き換わっている。
  private val redacted = File(context.cacheDir, "redacted.jpg")

  private fun redactedSource(): PhotoSource {
    original.copyTo(redacted, overwrite = true)
    ExifInterface(redacted.path).apply {
      setAttribute(ExifInterface.TAG_GPS_LATITUDE, "0/1,0/1,0/1")
      setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "0/1,0/1,0/1")
      saveAttributes()
    }
    return PhotoSource(Uri.fromFile(redacted).toString(), t0)
  }

  @Test
  fun add_skipsCopyWhoseLocationWasRemoved() = runBlocking {
    assertEquals(1, add(source(), redactedSource()).added.size)

    assertEquals(0, add(redactedSource()).added.size)
    assertEquals(1, photos().size)
  }

  @Test
  fun add_skipsOriginalOfAlreadyAddedCopy() = runBlocking {
    add(redactedSource())

    assertEquals(0, add(source()).added.size)
    assertEquals(1, photos().size)
  }

  @Test
  fun stage_reportsAlreadyAddedPhotoForTheStop() = runBlocking {
    add(source())

    val staged = add(source(stopId = Uuid.random()))

    assertEquals(emptyList<Any>(), staged.added)
    assertEquals(listOf(photos().single().id), staged.alreadyAdded)
  }

  @Test
  fun removingPhoto_deletesRowAndImage() = runBlocking {
    add(source())
    val id = photos().single().id

    kit.trackEdit.saveEdits(trackId, listOf(TrackEdit.RemovePhoto(id)))

    assertEquals(emptyList<Any>(), photos())
    assertNull(store.imagePath(id))
    assertEquals("端末の原本は残る", true, original.isFile)
  }

  @Test
  fun deletingTrack_deletesRowsAndImages() = runBlocking {
    add(source())
    val id = photos().single().id
    assertNotNull(store.imagePath(id))

    kit.trackEdit.delete(trackId)

    assertEquals(emptyList<Any>(), photos())
    assertNull(store.imagePath(id))
  }
}
