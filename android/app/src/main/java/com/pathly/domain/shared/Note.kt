package com.pathly.domain.shared

/**
 * メモ（場所のメモ・立ち寄りのメモ）。
 *
 * 前後の空白（全角の空白も）を落とし、空なら作れない。メモが無いことは `Note?` の null で表す。
 * 途中の改行・空白はそのまま残す。
 */
@JvmInline
value class Note private constructor(val value: String) {
  companion object {
    /** 入力・DB の値から作る。前後の空白を落として空なら null（メモなし）。 */
    fun of(raw: String?): Note? = raw?.trim()?.takeIf { it.isNotEmpty() }?.let(::Note)
  }
}
