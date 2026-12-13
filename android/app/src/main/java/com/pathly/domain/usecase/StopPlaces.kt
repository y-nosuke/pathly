package com.pathly.domain.usecase

import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId

/**
 * 場所の名前を Places で引く今の道（つなぎ。実装は data の `PlaceOperations`）。名前の解決をアウトボックスに移す #369 で消す。
 * 場所を作るのは場所の確保（`com.pathly.domain.place.PlaceAllocation`）。
 *
 * どちらもネットワークを呼ぶので、Unit of Work の中では呼ばず、`afterCommit` かロックを持ったまま Unit of Work の外で呼ぶ。
 */
interface StopPlaces {

  /** [placeId] の場所の名前をまだ引いていなければ Places で引く（ネットワーク。オフラインなら後で引く）。 */
  suspend fun resolvePlaceIfUnresolved(placeId: PlaceId)

  /** [trackId] の立ち寄りの、まだ名前を引いていない場所を Places で引く（ネットワーク。オフラインなら後で引く）。 */
  suspend fun resolveUnresolvedPlaces(trackId: TrackId)
}
