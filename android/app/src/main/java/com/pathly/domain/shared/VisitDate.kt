package com.pathly.domain.shared

import java.time.LocalDate

/**
 * 行った日（記録なしで行った → adr/0064）。**今日以前**でなければ作れない。
 *
 * 行きたいに入れた日より前でもよい。分からないことは `VisitDate?` の null で表す。
 * 今日は呼び出し側が渡す（値オブジェクトは時計を持たない。テストで日付を決められるように）。
 */
@JvmInline
value class VisitDate private constructor(val value: LocalDate) {
  companion object {
    /** [date] が [today] より後なら例外。 */
    fun of(date: LocalDate, today: LocalDate): VisitDate {
      require(!date.isAfter(today)) { "行った日が今日より後" }
      return VisitDate(date)
    }
  }
}
