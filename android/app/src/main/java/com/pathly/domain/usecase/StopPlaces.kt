package com.pathly.domain.usecase

import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId

/**
 * 立ち寄りを足す・付け替えるときに、行き先の場所を決める・片付ける今の道（つなぎ。実装は data の `PlaceOperations`）。
 *
 * 場所を作る・施設を焼き込む・使われない場所を見つけるのは、まだ場所の集約に移っていない（場所の確保は #368、場所の回収のポリシーは #367）。
 * アプリケーションサービスが Unit of Work の中から呼ぶ（同じトランザクションで書く）。[resolveUnresolvedPlaces] だけはネットワークを呼ぶので、
 * Unit of Work の中では呼ばず、`afterCommit` かロックを持ったまま Unit of Work の外で呼ぶ。
 */
interface StopPlaces {

  /** 再解析の候補の場所。施設が分かっていれば施設の同一性で、無ければ座標（30m）で寄せ、無ければ作る。施設の情報も焼き込む。 */
  suspend fun placeForCandidate(candidate: StopCandidate): PlaceId

  /** 手で足す立ち寄りの場所（→ `AddManualStopUseCase`）。名前・施設・解決の記録も付ける。 */
  suspend fun placeForManualStop(
    latitude: Double,
    longitude: Double,
    name: String?,
    googlePlaceId: String?,
    googleName: String?,
    forceNewPlace: Boolean,
  ): PlaceId

  /** 選び直しで選んだ施設の場所（施設の同一性で寄せ、無ければ作る）。 */
  suspend fun placeForChoice(chosen: PlaceSearchResult): PlaceId

  /** 選び直しで名前だけ入れたとき、[near] の場所の座標で、その名前の新しい場所を作る（座標で寄せない）。 */
  suspend fun newNamedPlaceAt(near: PlaceId, name: String): PlaceId

  /** 自動で片付けてよい場所か（検出が作った DETECTED で、立ち寄り・行きたい・行きたいの履歴・計画のどれからも使われていない）。 */
  suspend fun isDisposable(placeId: PlaceId): Boolean

  /** [trackId] の立ち寄りの、まだ名前を引いていない場所を Places で引く（ネットワーク。オフラインなら後で引く）。 */
  suspend fun resolveUnresolvedPlaces(trackId: TrackId)
}
