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

  private fun item(n: Long, day: Int, latitude: Double?, time: Int? = null) = PlanItemView(
    id = uuid(n),
    planId = uuid(1),
    dayIndex = day,
    position = n.toInt(),
    place = latitude?.let { PlanPlace(uuid(n + 100), "場所$n", it, 139.0) },
    title = "予定".takeIf { latitude == null },
    note = null,
    plannedTime = time,
    stayMinutes = null,
  )

  private fun detail(start: LocalDate?, days: Int, vararg items: PlanItemView) = PlanDetail(PlanView(Uuid.NIL, "計画", null, start, days, Date(0), Date(0)), items.toList())

  @Test
  fun eachDay_getsTheForecast_onItsFirstPlace() {
    val detail = detail(today, 2, item(1, 1, null), item(2, 1, 35.0), item(3, 1, 35.1), item(4, 2, 35.1))

    val targets = planForecastTargets(detail, today)

    assertEquals(listOf(uuid(2), uuid(4)), targets.map { it.itemId })
    assertEquals(listOf(today, today.plusDays(1)), targets.map { it.date })
  }

  @Test
  fun aFarPlace_getsTheForecastAgain_comparedWithTheLastShownPlace() {
    // 緯度 0.1 度は約 11km。35.4 は 35.0 から約 44km、35.5 は約 56km。次の 35.2 は 35.5 から約 33km。
    val detail = detail(today, 1, item(1, 1, 35.0), item(2, 1, 35.4), item(3, 1, 35.5), item(4, 1, 35.2), item(5, 1, 43.0))

    assertEquals(listOf(uuid(1), uuid(3), uuid(5)), planForecastTargets(detail, today).map { it.itemId })
  }

  @Test
  fun everyPlaceWithATime_getsTheForecast_howeverNear() {
    // 3 つ目（時刻なし）は、直前に天気を添えた時刻ありの行に近いので添えない。予定の行は時刻があっても添えない。
    val detail = detail(today, 1, item(1, 1, 35.0), item(2, 1, 35.0, time = 12 * 60), item(3, 1, 35.0), item(4, 1, null, time = 13 * 60), item(5, 1, 35.0, time = 23 * 60))

    assertEquals(listOf(uuid(1), uuid(2), uuid(5)), planForecastTargets(detail, today).map { it.itemId })
  }

  @Test
  fun aDayWithoutPlaces_isSkipped() {
    val detail = detail(today, 2, item(1, 1, null), item(2, 2, 35.0))

    assertEquals(listOf(uuid(2)), planForecastTargets(detail, today).map { it.itemId })
  }

  @Test
  fun anUndatedPlan_hasNoTargets() {
    assertEquals(emptyList<PlanForecastTarget>(), planForecastTargets(detail(null, 1, item(1, 1, 35.0)), today))
  }

  @Test
  fun pastDays_andDaysBeyondTheForecast_areSkipped() {
    // 昨日から 18 日間: 1 日目は過ぎた日、18 日目は 16 日より先。
    val items = (1..18).map { item(it.toLong(), it, 35.0) }.toTypedArray()

    val targets = planForecastTargets(detail(today.minusDays(1), 18, *items), today)

    assertEquals((2..17).map { uuid(it) }, targets.map { it.itemId })
  }
}
