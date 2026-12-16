package com.pathly.presentation.tracking

import com.pathly.domain.gateway.MapRegion
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.shared.GeoBounds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 記録画面の地図の上の検索窓（施設の登録と地域への移動を 1 つの窓で）。施設を選んだ後の取得は場所の編集
 * （[com.pathly.presentation.places.PlaceEditActions.fetchPlaceResult]）が受け持つ。
 */
class TrackingMapSearchActions(private val placeSearch: PlaceSearch) {
  private val selectedMode = MutableStateFlow(MapSearchMode.Place)

  /** 「場所｜地域」で最後に選んだほう。窓を開き直しても・タブを行き来しても残り、アプリが終わると「場所」に戻る。 */
  internal val mode: StateFlow<MapSearchMode> = selectedMode.asStateFlow()

  internal fun setMode(mode: MapSearchMode) {
    selectedMode.value = mode
  }

  /** 窓を開いたとき: 検索のセッションを始める（候補〜確定を 1 セッションにまとめて課金を抑える）。 */
  fun start() {
    placeSearch.startSession()
  }

  /** 施設と地域の候補を 1 回で返す。開いたときに地図に映っていた範囲 [bias] の中を優先する。 */
  suspend fun predictPlaces(query: String, bias: GeoBounds?): List<PlacePrediction> = placeSearch.predict(query, bias)

  /** 立ち寄りの追加中: 地名の候補（地域だけに絞る）。[bias] の範囲の中を優先する。 */
  suspend fun predictRegions(query: String, bias: GeoBounds?): List<PlacePrediction> = placeSearch.predict(query, bias, regionsOnly = true)

  /** 地域へ移動: 選んだ地名の範囲と中心。取れなければ null。 */
  suspend fun fetchRegion(placeId: String): MapRegion? = placeSearch.fetchRegion(placeId)
}
