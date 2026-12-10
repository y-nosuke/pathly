package com.pathly.domain.shared

/**
 * 自分で付けた場所の名前（`places.name`。Google の名前は入れない → docs/specs/glossary.md の「名前の2列」）。
 *
 * 前後の空白（全角の空白も）を落とし、空なら作れない。名前が無いことは `PlaceName?` の null で表す。
 */
@JvmInline
value class PlaceName private constructor(val value: String) {
  companion object {
    /** 入力・DB の値から作る。前後の空白を落として空なら null（名前なし）。 */
    fun of(raw: String?): PlaceName? = raw?.trim()?.takeIf { it.isNotEmpty() }?.let(::PlaceName)
  }
}
