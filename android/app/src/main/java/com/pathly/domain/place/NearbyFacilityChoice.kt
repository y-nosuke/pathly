package com.pathly.domain.place

/**
 * 自動の名前付けで、近くの施設の候補から 1 つに決める（→ docs/specs/stops.md の「名前が付く条件」・adr/0097）。
 * 決められないとき（候補が無い・競っている）は null。黙って 1 つに決めず、本人が行の「場所を選ぶ」から選ぶ。
 */
object NearbyFacilityChoice {

  /** 1 番目と 2 番目に近い候補の距離の差がこれ未満なら、競っているとみなす。 */
  const val COMPETING_GAP_METERS = 15.0

  /** 立ち寄り先になりにくい業種（Google の primaryType）。自動の名前付けでは候補にしない（手で選ぶ候補には出る）。 */
  private val NOT_A_DESTINATION = setOf("parking", "parking_lot", "parking_garage", "atm")

  /** @param distanceMeters 立ち寄りの地点からの距離。座標の分からない候補は null。 */
  fun <T> choose(candidates: List<T>, categoryCode: (T) -> String?, distanceMeters: (T) -> Double?): T? {
    val byDistance = candidates
      .filterNot { categoryCode(it) in NOT_A_DESTINATION }
      .map { it to distanceMeters(it) }
      .sortedBy { it.second ?: Double.MAX_VALUE }
    if (byDistance.size < 2) return byDistance.firstOrNull()?.first
    val (first, second) = byDistance
    val nearest = first.second ?: return null
    val next = second.second ?: return null
    return first.first.takeIf { next - nearest >= COMPETING_GAP_METERS }
  }
}
