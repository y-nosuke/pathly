package com.pathly.domain.place

import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId

// 場所の集約（[Place]）が出すイベント（→ docs/designs/domain-model.md の「場所」）。
// 受けるポリシーは [PlaceCreated]・[PlaceMerged]・[PlaceDeleted] だけ（→ docs/designs/domain-model.md の「ポリシー」）。

/** 場所の集約が出すイベント。 */
sealed interface PlaceEvent : DomainEvent {
  val placeId: PlaceId
}

/**
 * 作った（→ [Place.create]）。地域・名前はまだ無い。地域の解決をアウトボックスに積む（`RequestPlaceRegionPolicy` → adr/0074）。
 */
data class PlaceCreated(override val placeId: PlaceId) : PlaceEvent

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

/**
 * ほかの場所（[into]）に吸い込まれた（→ adr/0037。[placeId] は消える方）。行を消すのはポリシーの後なので、
 * 受けたポリシーは、まだ [placeId] を指している立ち寄り・計画の行を読んで [into] へ付け替える。
 */
data class PlaceMerged(override val placeId: PlaceId, val into: PlaceId) : PlaceEvent

/**
 * 消えた（手で消した・どこからも使われない自動の場所を回収した）。行を消すのはポリシーの後なので、
 * 受けたポリシーは、まだ [placeId] を指している計画の行を読んで消す。立ち寄りのある場所は消えない（[Place.delete]）。
 */
data class PlaceDeleted(override val placeId: PlaceId) : PlaceEvent
