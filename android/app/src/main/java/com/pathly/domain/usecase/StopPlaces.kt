package com.pathly.domain.usecase

import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId

/**
 * 立ち寄りを足す・付け替えるときに、行き先の場所を決める・片付ける今の道（つなぎ。実装は data の `PlaceOperations`）。
 *
 * 場所を作る・施設を焼き込むのは、まだ場所の集約に移っていない（場所の確保は #395）。使われない場所の回収はポリシー（`RecycleUnusedPlacesPolicy`）。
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

  /** 記録中に検出した滞在の場所（30m 以内の既存の場所に寄せ、無ければ検出の場所を作る → adr/0023）。 */
  suspend fun placeForDetectedStay(center: Coordinate): PlaceId

  /**
   * 「今ここを立ち寄り」の場所（手で足す立ち寄りと同じ決め方。候補を選んだら施設、名前だけなら 30m 以内の既存か新規）。
   * 名前も施設も選ばなかったときは、検出の立ち寄りと同じく後で自動で名前を引けるようにしておく。
   */
  suspend fun placeForLiveStop(latitude: Double, longitude: Double, name: String?, googlePlaceId: String?, googleName: String?): AllocatedPlace

  /** [placeId] の場所の名前をまだ引いていなければ Places で引く（ネットワーク。オフラインなら後で引く）。 */
  suspend fun resolvePlaceIfUnresolved(placeId: PlaceId)

  /** [trackId] の立ち寄りの、まだ名前を引いていない場所を Places で引く（ネットワーク。オフラインなら後で引く）。 */
  suspend fun resolveUnresolvedPlaces(trackId: TrackId)
}

/** 確保した場所。[created] はこの確保で新しく作ったか。 */
data class AllocatedPlace(val placeId: PlaceId, val created: Boolean)
