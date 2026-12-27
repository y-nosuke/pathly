package com.pathly.domain.query

import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/** 天気を出す日と地点。→ docs/specs/plans.md の「天気予報」 */
class PlanForecastTargetsTest {

  private val today = LocalDate.of(2026, 12, 27)

  private fun item(n: Long, day: Int, latitude: Double?) = PlanItemView(
    id = uuid(n),
    planId = uuid(1),
    dayIndex = day,
    position = n.toInt(),
    place = latitude?.let { PlanPlace(uuid(n + 100), "場所$n", it, 139.0) },
    title = "予定".takeIf { latitude == null },
    note = null,
    plannedTime = null,
    stayMinutes = null,
  )

  private fun detail(start: LocalDate?, days: Int, vararg items: PlanItemView) = PlanDetail(PlanView(Uuid.NIL, "計画", null, start, days, Date(0), Date(0)), items.toList())

  @Test
  fun eachDay_usesItsFirstPlace() {
    val detail = detail(today, 2, item(1, 1, null), item(2, 1, 35.0), item(3, 1, 36.0), item(4, 2, 37.0))

    val targets = planForecastTargets(detail, today)

    assertEquals(listOf(1 to 35.0, 2 to 37.0), targets.map { it.day to it.latitude })
    assertEquals(listOf(today, today.plusDays(1)), targets.map { it.date })
  }

  @Test
  fun aDayWithoutPlaces_isSkipped() {
    val detail = detail(today, 2, item(1, 1, null), item(2, 2, 35.0))

    assertEquals(listOf(2), planForecastTargets(detail, today).map { it.day })
  }

  @Test
  fun anUndatedPlan_hasNoTargets() {
    assertEquals(emptyList<PlanForecastTarget>(), planForecastTargets(detail(null, 1, item(1, 1, 35.0)), today))
  }

  @Test
  fun pastDays_andDaysBeyondTheForecast_areSkipped() {
    // 昨日から 18 日間: 1 日目は過ぎた日、18 日目は 16 日より先。
    val items = (1..18).map { item(it.toLong(), it, 35.0) }.toTypedArray()

    val days = planForecastTargets(detail(today.minusDays(1), 18, *items), today).map { it.day }

    assertEquals((2..17).toList(), days)
  }
}
