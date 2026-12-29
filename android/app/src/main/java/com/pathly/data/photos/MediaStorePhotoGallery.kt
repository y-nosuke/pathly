package com.pathly.data.photos

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/** [PhotoGallery] の実装（候補は MediaStore、撮影日時は MediaStore と Exif から）。 */
@Singleton
class MediaStorePhotoGallery @Inject constructor(
  @ApplicationContext private val context: Context,
) : PhotoGallery {

  private val logger = Logger("MediaStorePhotoGallery")

  override fun access(): PhotoAccess = when {
    granted(Manifest.permission.READ_MEDIA_IMAGES) -> PhotoAccess.ALL
    granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.SELECTED
    else -> PhotoAccess.NONE
  }

  override suspend fun takenBetween(from: Instant, to: Instant): List<GalleryPhoto> = withContext(Dispatchers.IO) {
    if (access() == PhotoAccess.NONE) return@withContext emptyList()
    val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val taken = MediaStore.Images.Media.DATE_TAKEN
    val path = MediaStore.Images.Media.RELATIVE_PATH
    read(emptyList()) {
      context.contentResolver.query(
        collection,
        arrayOf(MediaStore.Images.Media._ID, taken),
        "$taken BETWEEN ? AND ? AND $path LIKE 'DCIM/%' AND $path NOT LIKE '%Screenshot%'",
        arrayOf(from.toEpochMilli().toString(), to.toEpochMilli().toString()),
        "$taken ASC",
      )?.use { cursor ->
        buildList {
          while (cursor.moveToNext()) {
            add(GalleryPhoto(ContentUris.withAppendedId(collection, cursor.getLong(0)).toString(), Instant.ofEpochMilli(cursor.getLong(1))))
          }
        }
      }.orEmpty()
    }
  }

  override suspend fun takenAt(uri: String): Instant? = withContext(Dispatchers.IO) {
    // 写真選択ツールの列は、撮影日時の無い写真にファイルの更新時刻を返すので、Exif に日時があるときだけ使う。
    // 列の値を先に使うのは、時差の書かれていない写真を候補（MediaStore）と同じ時刻にするため。
    val exif = exifTakenAt(uri) ?: return@withContext null
    takenColumn(uri) ?: exif
  }

  private fun takenColumn(uri: String): Instant? = read(null) {
    context.contentResolver.query(uri.toUri(), arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use { cursor ->
      if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0 }?.let(Instant::ofEpochMilli) else null
    }
  }

  private fun exifTakenAt(uri: String): Instant? = read(null) {
    context.contentResolver.openInputStream(uri.toUri())?.use { stream ->
      val exif = ExifInterface(stream)
      val text = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: return@use null
      val local = LocalDateTime.parse(text, EXIF_DATE_TIME)
      // 時差が書かれていなければ、端末の時間帯で撮ったものとみなす。
      val offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
      if (offset != null) local.toInstant(ZoneOffset.of(offset)) else local.atZone(ZoneId.systemDefault()).toInstant()
    }
  }

  /** ギャラリーの読み出し。失敗は [fallback] にする（URI はファイル名を含みうるので、ログに出さない）。 */
  private fun <T> read(fallback: T, block: () -> T): T = try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logger.w("Failed to read the gallery: ${e.javaClass.simpleName}")
    fallback
  }

  private fun granted(permission: String): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

  private companion object {
    val EXIF_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
  }
}
