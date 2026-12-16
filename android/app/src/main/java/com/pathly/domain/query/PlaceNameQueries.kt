package com.pathly.domain.query

import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId

/** 名前の取り直し（経路詳細の「場所を取得」）が対象を引く読み出し（実装は data）。 */
interface PlaceNameQueries {

  /**
   * [trackId] の立ち寄りの場所のうち、施設が付いていないもの（→ adr/0025・0037）。引いたが見つからなかった場所も入る。
   * 別のまま残すと決めた場所・同じ施設の相手がいて確認待ちの場所は入れない（聞き直しても同じ答えになる）。
   */
  suspend fun loadPlacesWithoutFacility(trackId: TrackId): List<PlaceId>
}
