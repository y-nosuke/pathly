package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.Date

/**
 * 写真の原本 1 つ（→ docs/specs/photos.md の「原本」・docs/adr/0091）。中身が同じなら 1 行で、複数の経路の写真が同じ行を使う。
 * 原本の写しを持たずに足した写真には行が無い。使う写真が無くなった行は、R2 のごみ箱に移したら消す。
 *
 * [key] は R2 の名前（版ごとの接頭辞より後ろ）。送るまでは null。[takenAt] は名前を作るのに使う（送る前に写真を外すことがあるため、
 * ここにも持つ。撮影日時が分からなければ null）。[state] は [STATE_PENDING] か [STATE_SENT]。
 */
@Entity(tableName = "originals")
data class OriginalEntity(
  @PrimaryKey
  val contentHash: String,
  val takenAt: Date?,
  val key: String?,
  val state: String,
) {
  companion object {
    const val STATE_PENDING = "PENDING"
    const val STATE_SENT = "SENT"
  }
}
