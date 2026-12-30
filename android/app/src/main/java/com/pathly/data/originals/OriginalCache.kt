package com.pathly.data.originals

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 取ってきた（送り終えた）原本のキャッシュ（→ docs/specs/photos.md の「取ってくる」）。アプリのキャッシュ領域に置くので、書き出しと
 * 自動バックアップには入らず、端末の空きが減ると OS が消すことがある。[maxBytes] を超えたら、長く開いていないものから消す。
 */
@Singleton
class OriginalCache internal constructor(
  private val dir: File,
  private val maxBytes: Long,
) {
  @Inject
  constructor(@ApplicationContext context: Context) : this(File(context.cacheDir, "originals"), MAX_BYTES)

  /** [contentHash] の原本を置く場所。 */
  fun file(contentHash: String): File = File(dir, contentHash)

  /** キャッシュにあれば返し、開いた時刻を記す。 */
  fun get(contentHash: String): File? = file(contentHash).takeIf { it.isFile }?.also { it.setLastModified(System.currentTimeMillis()) }

  /** [source] をキャッシュに移す（移せなければ消すだけ。また取ってこられるため）。 */
  fun put(contentHash: String, source: File) {
    try {
      dir.mkdirs()
      source.copyTo(file(contentHash), overwrite = true)
      file(contentHash).setLastModified(System.currentTimeMillis())
      trim()
    } catch (e: IOException) {
      file(contentHash).delete()
    } finally {
      source.delete()
    }
  }

  fun delete(contentHash: String) {
    file(contentHash).delete()
  }

  /** 上限を超えた分を、古いものから消す。 */
  fun trim() {
    var total = 0L
    dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach {
      total += it.length()
      if (total > maxBytes) it.delete()
    }
  }

  private companion object {
    const val MAX_BYTES = 500L * 1024 * 1024
  }
}
