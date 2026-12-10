package com.pathly.domain.shared

import java.time.Duration
import java.time.Instant
import java.util.Date

/**
 * 立ち寄りの期間（到着〜出発）。**到着 ≤ 出発**でなければ作れない。
 *
 * 到着 = 出発もありうる（押してすぐ離れた「今ここを立ち寄り」）。この決まりはここだけに置き、集約に同じ決まりを書かない。
 * 中は `Instant` で持つ（`Date` は書き換えられるので、値オブジェクトの中に持たない）。
 */
data class StayPeriod(val arrival: Instant, val departure: Instant) {
  init {
    require(!arrival.isAfter(departure)) { "到着が出発より後" }
  }

  /** 滞在の長さ。 */
  val duration: Duration get() = Duration.between(arrival, departure)

  /** 到着（今の素の型。Entity・画面へ渡すとき）。 */
  fun arrivalAsDate(): Date = Date.from(arrival)

  /** 出発（今の素の型。Entity・画面へ渡すとき）。 */
  fun departureAsDate(): Date = Date.from(departure)

  companion object {
    /** 今の素の型（2 つの `Date`）から作る。到着が出発より後なら例外。 */
    fun of(arrival: Date, departure: Date): StayPeriod = StayPeriod(arrival.toInstant(), departure.toInstant())
  }
}
