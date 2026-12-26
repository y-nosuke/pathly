package com.pathly.domain.usecase

import com.pathly.domain.place.PickedFacility
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceName
import kotlin.uuid.Uuid

/**
 * 立ち寄りの場所を選ぶシートで選んだ場所（どれか 1 つ。混ぜない → docs/specs/stops.md の「場所を選ぶシート」）。
 * 「今ここを立ち寄り」（[LiveStopUseCase.start]）と「場所を選び直す」（[StopEditUseCase.reassign]）で使う。
 */
sealed interface StopPlaceChoice {
  /** 登録済みの場所（近くの候補・地図のマーカー・今の場所）。作らず、名前も施設も変えない。 */
  data class Existing(val placeId: Uuid) : StopPlaceChoice

  /** 施設（近くの施設・名前で検索・地図の施設）。施設の同一性で寄せ、無ければ施設の座標で作る。座標は施設のもの。 */
  data class Facility(val facility: PickedFacility, val latitude: Double, val longitude: Double) : StopPlaceChoice

  /**
   * 新しい場所（名前は任意）。近くに場所があっても寄せない。作る地点は [at]（地図の空き地点を指したとき）、無ければ
   * 立ち寄りの地点（「今ここ」なら押した地点、選び直しなら前の場所の地点）。
   */
  data class New(val name: String?, val at: Coordinate? = null) : StopPlaceChoice {
    /**
     * 自分で決めた新しい場所か（名前を入れた・地図の空き地点を指した）。そうなら、確定したあとに近くの施設へ自動で
     * 紐付けない（未命名なら未命名のまま。「地図で指して足す」と同じ）。何も選ばずに確定したときだけ、検出の立ち寄りと同じく紐付ける。
     */
    val decidedByUser: Boolean get() = PlaceName.of(name) != null || at != null
  }
}
