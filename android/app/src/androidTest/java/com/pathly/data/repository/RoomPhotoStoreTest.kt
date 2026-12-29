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
import com.pathly.domain.photo.PhotoAddCount
import com.pathly.domain.photo.PhotoSource
import com.pathly.domain.track.Track
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import kotlin.uuid.Uuid

/** 写真の置き場（[RoomPhotoStore]）を本物の Room とファイルで通す。→ docs/specs/photos.md の「持ち方」 */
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
    store.deleteImages(store.idsOfTrack(trackId))
    database.close()
    original.delete()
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

  private fun imageCount() = File(context.filesDir, PhotoFiles.DIRECTORY).listFiles()?.size ?: 0

  private fun size(path: String): Pair<Int, Int> {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, options)
    return options.outWidth to options.outHeight
  }

  @Test
  fun add_keepsShrunkCopyWithoutLocation() = runBlocking {
    assertEquals(1, store.add(trackId, listOf(source())).added)

    val photo = photos().single()
    val path = requireNotNull(store.imagePath(photo.id))
    assertEquals(2048 to 1536, size(path))
    assertNull(ExifInterface(path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    assertEquals(t0, photo.takenAt)
  }

  @Test
  fun add_doesNotEnlargeSmallPhoto() = runBlocking {
    writeOriginal(800, 600)

    store.add(trackId, listOf(source()))

    assertEquals(800 to 600, size(requireNotNull(store.imagePath(photos().single().id))))
  }

  @Test
  fun add_skipsSamePhotoUnreadablePhotoAndMissingTrack() = runBlocking {
    val before = imageCount()
    val unreadable = PhotoSource(Uri.fromFile(File(context.cacheDir, "none.jpg")).toString(), t0)
    assertEquals(PhotoAddCount(added = 1, failed = 1), store.add(trackId, listOf(source(), source(), unreadable)))
    assertEquals(0, store.add(Uuid.random(), listOf(source())).added)

    assertEquals(1, photos().size)
    assertEquals("画像が余分に残らない", before + 1, imageCount())
  }

  @Test
  fun add_assignsStopToAlreadyAddedPhoto() = runBlocking {
    store.add(trackId, listOf(source()))
    val stopId = Uuid.random()

    assertEquals(0, store.add(trackId, listOf(source(stopId = stopId))).added)

    assertEquals(stopId, photos().single().stopId)
  }

  @Test
  fun remove_deletesRowAndImage() = runBlocking {
    store.add(trackId, listOf(source()))
    val id = photos().single().id

    store.remove(listOf(id))

    assertEquals(emptyList<Any>(), photos())
    assertNull(store.imagePath(id))
    assertEquals("端末の原本は残る", true, original.isFile)
  }

  @Test
  fun deletingTrack_deletesRowsAndImages() = runBlocking {
    store.add(trackId, listOf(source()))
    val id = photos().single().id
    assertNotNull(store.imagePath(id))

    kit.trackEdit.delete(trackId)

    assertEquals(emptyList<Any>(), photos())
    assertNull(store.imagePath(id))
  }
}
