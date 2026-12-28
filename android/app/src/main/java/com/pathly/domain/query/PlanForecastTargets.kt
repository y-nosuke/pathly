package com.pathly.domain.query

import com.pathly.domain.shared.Geo
import java.time.LocalDate
import kotlin.uuid.Uuid

/** 予報を出せる先の日数（今日を含む）。 */
const val FORECAST_DAYS = 16

/** 着く時刻の無い行は、直前に天気を出した場所からこれ以上離れていれば天気を添える。 */
const val WEATHER_AGAIN_METERS = 50_000.0

/** 天気を添える場所の行と、その日付・地点。 */
data class PlanForecastTarget(val itemId: Uuid, val date: LocalDate, val latitude: Double, val longitude: Double)

/**
 * 天気を添える行: 日付があって今日から [FORECAST_DAYS] 日の内の日の、**着く時刻のある場所の行**すべてと、
 * 時刻の無い行のうち**最初の場所の行**と直前に天気を添えた場所から [WEATHER_AGAIN_METERS] 以上離れた行
 * （→ docs/specs/plans.md の「天気予報」・adr/0087）。
 */
fun planForecastTargets(detail: PlanDetail, today: LocalDate): List<PlanForecastTarget> {
  val last = today.plusDays(FORECAST_DAYS - 1L)
  return (1..detail.plan.dayCount).flatMap { day ->
    val date = detail.plan.dateOf(day)?.takeIf { it in today..last } ?: return@flatMap emptyList()
    buildList {
      detail.itemsOn(day).forEach { item ->
        val place = item.place ?: return@forEach
        val previous = lastOrNull()
        if (item.plannedTime != null || previous == null || Geo.distanceMeters(previous.latitude, previous.longitude, place.latitude, place.longitude) >= WEATHER_AGAIN_METERS) {
          add(PlanForecastTarget(item.id, date, place.latitude, place.longitude))
        }
      }
    }
  }
}
