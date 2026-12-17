package com.pathly.presentation.plans

import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.StopView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

class MergedActualsTest {

  private val zone = ZoneId.of("Asia/Tokyo")
  private val day1 = LocalDate.of(2026, 11, 30)
  private val day2 = day1.plusDays(1)

  private fun row(id: Uuid, day: Int, placeId: Uuid?) = PlanItemView(
    id = id,
    planId = uuid(1),
    dayIndex = day,
    position = 0,
    place = placeId?.let { PlanPlace(it, "場所$it", 35.0, 135.0) },
    title = if (placeId == null) "メモ" else null,
    note = null,
    plannedTime = null,
    stayMinutes = null,
  )

  private fun stop(id: Uuid, placeId: Uuid, date: LocalDate, hour: Int): ActualStop {
    val at = Date.from(date.atTime(hour, 0).atZone(zone).toInstant())
    return ActualStop(
      StopView(id, PlaceView(placeId, "場所${placeId.n}", 35.0, 135.0, null, null, null, null, null, Date(0), Date(0)), uuid(1), at, at),
      onRecording = false,
      live = false,
      date = date,
    )
  }

  private val dayOf: (LocalDate?) -> Int? = { date -> date?.let { (it.toEpochDay() - day1.toEpochDay() + 1).toInt().takeIf { d -> d in 1..2 } } }

  @Test
  fun plannedVisits_attachToTheRow_andUnplannedOnes_goAfterTheLastEarlierVisitedRow() {
    // 1日目: 計画は A（10）→ メモ → B（20）。実際は A 10時 → X 11時（予定外）→ Y 8時（予定外・どれより前）。
    val items = listOf(row(uuid(1), 1, uuid(10)), row(uuid(2), 1, null), row(uuid(3), 1, uuid(20)), row(uuid(4), 2, uuid(30))).associateBy { it.id }
    val slots = listOf(PlanSlotKey.Day(1), PlanSlotKey.Row(uuid(1)), PlanSlotKey.Row(uuid(2)), PlanSlotKey.Row(uuid(3)), PlanSlotKey.Day(2), PlanSlotKey.Row(uuid(4)))
    val stops = listOf(stop(uuid(101), uuid(10), day1, 10), stop(uuid(102), uuid(99), day1, 11), stop(uuid(103), uuid(98), day1, 8))

    val merged = mergeActuals(slots, items, stops, dayOf)

    assertEquals(listOf(uuid(101)), merged.visitsByPlace.getValue(uuid(10)).map { it.stop.id })
    assertEquals("A の後ろ", listOf(uuid(102)), merged.unplannedAfter.getValue(MergedActuals.afterRowKey(uuid(1))).map { it.stop.id })
    assertEquals("どの行より前なら日の頭", listOf(uuid(103)), merged.unplannedAfter.getValue(MergedActuals.dayStartKey(1)).map { it.stop.id })
  }

  @Test
  fun aPlannedPlaceVisitedOnAnotherDay_staysOnItsRow_andDoesNotAnchorThatDay() {
    // A は 1 日目の予定だが 2 日目に行った。2 日目の予定外 X は、A を手がかりにせず 2 日目の頭へ。
    val items = listOf(row(uuid(1), 1, uuid(10)), row(uuid(4), 2, uuid(30))).associateBy { it.id }
    val slots = listOf(PlanSlotKey.Day(1), PlanSlotKey.Row(uuid(1)), PlanSlotKey.Day(2), PlanSlotKey.Row(uuid(4)))
    val stops = listOf(stop(uuid(101), uuid(10), day2, 9), stop(uuid(102), uuid(99), day2, 10))

    val merged = mergeActuals(slots, items, stops, dayOf)

    assertEquals(listOf(uuid(101)), merged.visitsByPlace.getValue(uuid(10)).map { it.stop.id })
    assertEquals(listOf(uuid(102)), merged.unplannedAfter.getValue(MergedActuals.dayStartKey(2)).map { it.stop.id })
  }

  @Test
  fun unplannedStops_outsideThePlanDays_goToTheEnd() {
    val items = listOf(row(uuid(1), 1, uuid(10))).associateBy { it.id }
    val slots = listOf(PlanSlotKey.Day(1), PlanSlotKey.Row(uuid(1)))

    val merged = mergeActuals(slots, items, listOf(stop(uuid(102), uuid(99), day1.minusDays(3), 10)), dayOf)

    assertEquals(listOf(uuid(102)), merged.outside.map { it.stop.id })
    assertEquals(emptyMap<String, List<ActualStop>>(), merged.unplannedAfter)
  }
}
