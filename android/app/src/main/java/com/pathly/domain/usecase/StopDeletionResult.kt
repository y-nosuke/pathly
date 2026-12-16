package com.pathly.domain.usecase

/**
 * 立ち寄り（stop）の一括削除の結果。選択した訪問はすべて削除する。
 * 参照が無くなった検出由来の場所は、立ち寄りが変わったことを受けたポリシーが場所ごと回収する（→ docs/specs/places.md の「消す」）。
 */
data class StopDeletionResult(
  /** 実際に削除した立ち寄り（訪問）の件数。 */
  val stopsDeleted: Int,
)
