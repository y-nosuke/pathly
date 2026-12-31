package com.pathly.data.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import com.pathly.domain.shared.Coordinate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

/**
 * 写真の縮小版のファイル（アプリの内部の `photos/<id>.jpg`）。端末の自動バックアップの除外（res/xml）と置き場所を揃える。
 *
 * 作り直すと Exif は引き継がれないので、位置情報は残らない。向きは読むときに画素へ反映される。
 */
@Singleton
class PhotoFiles @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private val dir get() = File(context.filesDir, DIRECTORY)

  // 保存するまでの置き場。[DIRECTORY] の下に置くので、端末の自動バックアップからは一緒に外れる。
  private val draftDir get() = File(dir, "draft")

  // R2 に送るまでの原本の写し。[DIRECTORY] の下なので、端末の自動バックアップからは外れ、機種変更の引き継ぎには入る。
  private val originalDir get() = File(dir, "original")

  fun file(id: Uuid): File = File(dir, "$id.jpg")

  /** 送るのを待つ原本の写し。同じ原本は 1 つなので、名前は中身のハッシュ。 */
  fun originalFile(contentHash: String): File = File(originalDir, contentHash)

  private fun draftOriginalFile(id: Uuid): File = File(draftDir, "$id.original")

  fun draftFile(id: Uuid): File = File(draftDir, "$id.jpg")

  /** [uri] の中身の SHA-256（16 進）。読めなければ例外。 */
  fun contentHash(uri: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val input = context.contentResolver.openInputStream(uri.toUri()) ?: throw IOException("Cannot open")
    input.use { stream ->
      val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
      while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().toHexString()
  }

  /**
   * [uri] の画像の中身のハッシュ（縮小版にしてから取る）。写真選択ツールは位置情報を書き換えた写しを渡すので、
   * ファイル全体の [contentHash] が違っても、同じ写真ならこれは同じ。読めなければ例外。
   */
  fun imageHash(uri: String): String = MessageDigest.getInstance("SHA-256").digest(shrunkJpeg(uri)).toHexString()

  /** 一時置き場の画像が、[path] の縮小版と同じか。 */
  fun sameImage(draftId: Uuid, path: String): Boolean {
    val draft = draftFile(draftId)
    val other = File(path)
    return draft.length() == other.length() && draft.readBytes().contentEquals(other.readBytes())
  }

  /** [uri] の画像を長辺 [MAX_EDGE] 以下の JPEG にした中身。同じ画素からは同じ中身になる。 */
  private fun shrunkJpeg(uri: String): ByteArray {
    val source = ImageDecoder.createSource(context.contentResolver, uri.toUri())
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
      // ハードウェアの画素は圧縮できないので、ソフトウェアの画素で読む。
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      val longEdge = maxOf(info.size.width, info.size.height)
      if (longEdge > MAX_EDGE) {
        val scale = MAX_EDGE.toDouble() / longEdge
        decoder.setTargetSize(
          (info.size.width * scale).roundToInt().coerceAtLeast(1),
          (info.size.height * scale).roundToInt().coerceAtLeast(1),
        )
      }
    }
    try {
      val output = ByteArrayOutputStream()
      if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) throw IOException("Cannot compress")
      return output.toByteArray()
    } finally {
      bitmap.recycle()
    }
  }

  /** [uri] の画像の縮小版を一時置き場に置く。読めなければ例外。 */
  fun writeDraft(id: Uuid, uri: String) {
    val jpeg = shrunkJpeg(uri)
    draftDir.mkdirs()
    // 書きかけのファイルを画像として読ませないよう、別の名前に書いてから入れ替える。
    val staged = File(draftDir, "$id.tmp")
    try {
      staged.writeBytes(jpeg)
      if (!staged.renameTo(draftFile(id))) throw IOException("Cannot rename")
    } finally {
      staged.delete()
    }
  }

  /**
   * [uri] の原本（位置情報を含めたまま）を一時置き場に写す。位置情報つきで読めないとき（許可が無い・写真選択ツール）は、
   * 読める中身を写す。読めなければ例外。
   */
  fun writeDraftOriginal(id: Uuid, uri: String) {
    draftDir.mkdirs()
    val staged = File(draftDir, "$id.original.tmp")
    try {
      openOriginal(uri.toUri()).use { input -> staged.outputStream().use { input.copyTo(it) } }
      if (!staged.renameTo(draftOriginalFile(id))) throw IOException("Cannot rename")
    } finally {
      staged.delete()
    }
  }

  /**
   * 下書きの原本の写しに書かれた撮った場所。写しが無い・位置情報が無い（取り除かれて 0,0 のものも）なら null。
   * 座標はログに出さない。
   */
  fun draftLocation(id: Uuid): Coordinate? {
    val file = draftOriginalFile(id)
    if (!file.isFile) return null
    return try {
      val latLong = FloatArray(2)
      if (!ExifInterface(file.path).getLatLong(latLong)) return null
      val (latitude, longitude) = latLong.map { it.toDouble() }
      val valid = latitude in -90.0..90.0 && longitude in -180.0..180.0 && (latitude != 0.0 || longitude != 0.0)
      if (valid) Coordinate(latitude, longitude) else null
    } catch (e: IOException) {
      null
    }
  }

  private fun openOriginal(uri: Uri): InputStream {
    val resolver = context.contentResolver
    val original = try {
      resolver.openInputStream(MediaStore.setRequireOriginal(uri))
    } catch (e: Exception) {
      null
    }
    return original ?: resolver.openInputStream(uri) ?: throw IOException("Cannot open")
  }

  /**
   * 一時置き場の画像を本来の置き場へ写す。保存が失敗してもやり直せるように、一時置き場のものは残す。
   * 原本の写しもあれば写す（写せなくても写真の保存は止めない）。
   */
  fun promote(id: Uuid, contentHash: String) {
    draftFile(id).copyTo(file(id), overwrite = true)
    val original = draftOriginalFile(id)
    if (!original.isFile) return
    try {
      original.copyTo(originalFile(contentHash), overwrite = true)
    } catch (e: IOException) {
      originalFile(contentHash).delete()
    }
  }

  /** 控え（`originals`）に無い原本の写しを消す（保存に失敗したときに残ったもの）。 */
  fun deleteOriginalsExcept(contentHashes: Set<String>) {
    originalDir.listFiles()?.filterNot { it.name in contentHashes }?.forEach { it.delete() }
  }

  /** 縮小版を消す。原本の写しは、原本の同期が扱う。 */
  fun delete(id: Uuid) {
    file(id).delete()
  }

  fun deleteDraft(id: Uuid) {
    draftFile(id).delete()
    draftOriginalFile(id).delete()
  }

  /** 前の起動で残った下書きの画像を消す（下書きは画面の中だけにあるので、起動をまたがない）。 */
  fun clearDrafts() {
    draftDir.deleteRecursively()
  }

  companion object {
    const val DIRECTORY = "photos"
    const val MAX_EDGE = 2048
    private const val JPEG_QUALITY = 85
  }
}
