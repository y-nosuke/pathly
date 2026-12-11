package com.pathly.domain.place

import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId

// 場所の集約（[Place]）が出すイベント（→ docs/designs/domain-model.md の「場所」）。
// どれもまだ受けるポリシーは無い（場所をまとめる・消すは #367、アウトボックスは #369 が足す）。

/** 場所の集約が出すイベント。 */
sealed interface PlaceEvent : DomainEvent {
  val placeId: PlaceId
}

/** 名前・メモを直した。 */
data class PlaceEdited(override val placeId: PlaceId) : PlaceEvent

/** 行きたいに入れた・外した・優先度を変えた。 */
data class WishChanged(override val placeId: PlaceId) : PlaceEvent

/** 行きたいが「行った」で終わった（立ち寄りで・記録なしで）。履歴に 1 回増えた。 */
data class WishFulfilled(override val placeId: PlaceId) : PlaceEvent

/** 終わらせた立ち寄りを失った回を履歴から消し、行きたいに戻した（→ adr/0065）。 */
data class WishRestored(override val placeId: PlaceId) : PlaceEvent

/** 施設に紐付けた（または、同じ施設を持つ相手がいて確認待ちになった）。 */
data class PlaceLinked(override val placeId: PlaceId) : PlaceEvent

/** 地域を引いた。 */
data class PlaceRegionResolved(override val placeId: PlaceId) : PlaceEvent
