package com.pathly.domain.query

import java.time.LocalDate

/** 予報を出せる先の日数（今日を含む）。 */
const val FORECAST_DAYS = 16

/** 天気を出す日と、その地点。 */
data class PlanForecastTarget(val day: Int, val date: LocalDate, val latitude: Double, val longitude: Double)

/**
 * 天気を出す日: 日付があり、今日から [FORECAST_DAYS] 日の内で、場所の行がある日。地点はその日の最初の場所の行
 * （→ docs/specs/plans.md の「天気予報」）。
 */
fun planForecastTargets(detail: PlanDetail, today: LocalDate): List<PlanForecastTarget> {
  val last = today.plusDays(FORECAST_DAYS - 1L)
  return (1..detail.plan.dayCount).mapNotNull { day ->
    val date = detail.plan.dateOf(day)?.takeIf { it in today..last } ?: return@mapNotNull null
    val place = detail.items.firstNotNullOfOrNull { item -> item.place?.takeIf { item.dayIndex == day } } ?: return@mapNotNull null
    PlanForecastTarget(day, date, place.latitude, place.longitude)
  }
}
