package com.pathly.domain.place

import com.pathly.domain.shared.DeferredEvent
import com.pathly.domain.shared.PlaceId

// 場所について後で処理するイベント（アウトボックス → adr/0074・docs/designs/domain-model.md の「後で処理するイベント」）。
// 積むのはポリシー（`RequestPlaceNamePolicy`・`RequestPlaceRegionPolicy`）、処理するのはアウトボックスのワーカーから呼ぶ
// `ResolvePlaceNameUseCase`・`ResolvePlaceRegionUseCase`。

/** 場所について後で処理するイベント。 */
sealed interface PlaceResolutionRequest : DeferredEvent {
  val placeId: PlaceId
}

/** 場所の名前（施設）を Places で引く（→ adr/0014。1 つの場所に 1 回）。 */
data class ResolvePlaceName(override val placeId: PlaceId) : PlaceResolutionRequest

/** 場所の地域を Geocoder で引く（→ adr/0029）。 */
data class ResolvePlaceRegion(override val placeId: PlaceId) : PlaceResolutionRequest
