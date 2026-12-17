package com.pathly.domain.query

import com.pathly.domain.plan.PlanStatus
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/** 完了の条件と、保存のときに新しく当たったかの比べ方（→ docs/specs/plans.md の「完了にするか聞く」）。 */
class PlanCompletionTest {

  private val zone = ZoneId.of("Asia/Tokyo")
  private val today = LocalDate.of(2026, 11, 30)

  private fun plan(start: LocalDate?, days: Int, status: PlanStatus = PlanStatus.TRAVELING) = PlanView(uuid(1), "鎌倉", null, start, days, Date(0), Date(0), status = status)

  private fun detail(plan: PlanView, vararg placeIds: Uuid) = PlanDetail(
    plan,
    placeIds.mapIndexed { i, id -> PlanItemView(uuid(i + 1), uuid(1), 1, i, PlanPlace(id, "場所${id.n}", 35.0, 139.0), null, null, null, null) },
  )

  private fun start(trackId: Uuid, day: LocalDate, active: Boolean = false) = TrackStart(trackId, Date.from(day.atTime(10, 0).atZone(zone).toInstant()), active)

  private fun check(detail: PlanDetail, visited: Set<Uuid>, starts: List<TrackStart> = listOf(start(uuid(1), today))) = PlanCompletion.check(
    detail,
    linked = starts.mapTo(HashSet()) { it.trackId },
    starts = starts,
    visits = visited.map { TrackVisit(uuid(1), it) },
    today = today,
    zone = zone,
  )

  @Test
  fun lastDayReached_onTheLastDay_evenWithPlacesLeft() {
    val c = check(detail(plan(today.minusDays(1), 2), uuid(1), uuid(2)), visited = setOf(uuid(1)))!!
    assertFalse(c.allVisited)
    assertTrue(c.met)
    assertEquals("今日が最後の日です", c.message)
  }

  @Test
  fun notMet_inTheMiddleOfATrip_withPlacesLeft() {
    val c = check(detail(plan(today, 3), uuid(1), uuid(2)), visited = setOf(uuid(1)))!!
    assertFalse(c.met)
    assertNull(c.message)
  }

  @Test
  fun allVisited_comesFirstInTheMessage() {
    val c = check(detail(plan(today.minusDays(5), 2), uuid(1), uuid(2), uuid(1)), visited = setOf(uuid(1), uuid(2)))!!
    assertTrue(c.allVisited)
    assertEquals("計画した場所にすべて行きました", c.message)
  }

  @Test
  fun aPlanWithoutPlaces_countsAsAllVisited() {
    assertTrue(check(detail(plan(today, 3)), visited = emptySet())!!.allVisited)
  }

  @Test
  fun afterTheLastDay_saysItPassed() {
    assertEquals("最後の日が過ぎました", check(detail(plan(today.minusDays(3), 1), uuid(1)), visited = emptySet())!!.message)
  }

  @Test
  fun undatedPlan_countsDaysFromTheFirstLinkedTrack() {
    val trip = detail(plan(null, 3), uuid(1))
    assertFalse("1 日目の夜は当たらない", check(trip, emptySet(), listOf(start(uuid(1), today)))!!.met)
    assertTrue("3 日目は最後の日", check(trip, emptySet(), listOf(start(uuid(1), today.minusDays(2))))!!.lastDayReached)
    assertTrue("日帰りはその日に当たる", check(detail(plan(null, 1), uuid(1)), emptySet())!!.lastDayReached)
  }

  @Test
  fun notACandidate_unlessTravelingAndNotRecording() {
    assertNull("準備中", check(detail(plan(today, 1, PlanStatus.PLANNING)), emptySet()))
    assertNull("完了", check(detail(plan(today, 1, PlanStatus.DONE)), emptySet()))
    assertNull("中止", check(detail(plan(today, 1, PlanStatus.CANCELLED)), emptySet()))
    assertNull("記録中", check(detail(plan(today, 1)), emptySet(), listOf(start(uuid(1), today, active = true))))
  }

  @Test
  fun newlyMet_comparesEachConditionOnItsOwn() {
    val lastDayOnly = PlanCompletionCheck(allVisited = false, lastDay = today, today = today)
    val lastDayAndVisited = lastDayOnly.copy(allVisited = true)
    assertTrue("最後の日に場所を外して、すべて訪れたになった", lastDayAndVisited.newlyMetSince(lastDayOnly))
    assertFalse("名前やメモだけ（どれも変わらない）", lastDayOnly.newlyMetSince(lastDayOnly))
    assertFalse("すでにすべて訪れていて、もう一度保存", lastDayAndVisited.newlyMetSince(lastDayAndVisited))
    val beforeTheLastDay = PlanCompletionCheck(allVisited = false, lastDay = today.plusDays(2), today = today)
    assertTrue("日付を縮めて今日が最後の日になった", lastDayOnly.newlyMetSince(beforeTheLastDay))
    assertTrue("最後の日を過去にした", lastDayOnly.copy(lastDay = today.minusDays(1)).newlyMetSince(beforeTheLastDay))
    assertFalse("最後の日から過去にしただけ（同じ条件）", lastDayOnly.copy(lastDay = today.minusDays(1)).newlyMetSince(lastDayOnly))
    assertFalse("場所を足した（当たらなくなった）", beforeTheLastDay.newlyMetSince(beforeTheLastDay.copy(allVisited = true)))
    assertTrue("保存の前は候補でなかった（初めて経路が付いた）", lastDayOnly.newlyMetSince(null))
    assertFalse("候補になったが当たらない", beforeTheLastDay.newlyMetSince(null))
  }
}
