package com.pathly.data.originals

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH_AND_NAME = DateTimeFormatter.ofPattern("yyyy/MM/yyyy-MM-dd_HHmmss", Locale.ROOT)
private const val HASH_LENGTH = 8

/**
 * 原本の名前。アプリが無くても R2 の画面で探して開けるように、撮った年月で分け、撮った日時と拡張子を持つ
 * （→ docs/adr/0089）。同じ秒の別の写真は、中身のハッシュの先頭で分かれる。撮影日時の分からない写真は、`undated/` に
 * 中身のハッシュの名前で置く。
 */
internal fun originalKey(takenAt: Instant?, zone: ZoneId, contentHash: String, bytes: ByteArray): String {
  val name = if (takenAt == null) "undated/$contentHash" else "${MONTH_AND_NAME.format(takenAt.atZone(zone))}_${contentHash.take(HASH_LENGTH)}"
  return "$name.${extensionOf(bytes)}"
}

/** 中身の先頭で形式を見分ける。分からなければ bin。 */
private fun extensionOf(bytes: ByteArray): String {
  val head = String(bytes, 0, minOf(bytes.size, 12), Charsets.ISO_8859_1)
  return when {
    head.startsWith("\u00FF\u00D8\u00FF") -> "jpg"
    head.startsWith("\u0089PNG") -> "png"
    head.startsWith("GIF8") -> "gif"
    head.startsWith("RIFF") && head.drop(8) == "WEBP" -> "webp"
    head.drop(4).startsWith("ftypavi") -> "avif"
    head.drop(4).startsWith("ftyp") -> "heic"
    else -> "bin"
  }
}
