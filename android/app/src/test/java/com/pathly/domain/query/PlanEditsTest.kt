package com.pathly.domain.query

import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

class PlanEditsTest {

  private fun place(id: Uuid) = PlanPlace(id, "場所${id.n}", 35.0, 135.0)

  private fun item(id: Uuid, day: Int, position: Int, placeId: Uuid? = id) = PlanItemView(
    id = id,
    planId = uuid(1),
    dayIndex = day,
    position = position,
    place = placeId?.let { place(it) },
    title = if (placeId == null) "メモ${id.n}" else null,
    note = null,
    plannedTime = null,
    stayMinutes = null,
  )

  private fun plan(days: Int, vararg items: PlanItemView) = PlanDetail(PlanView(uuid(1), "計画", null, null, days, Date(0), Date(0)), items.toList())

  private fun PlanDetail.layout(): List<Pair<Long, Int>> = items.map { it.id.n to it.dayIndex }

  @Test
  fun withDates_shrinkingMovesRowsOfRemovedDaysToTheEndOfTheLastDay() {
    val detail = plan(3, item(uuid(1), 1, 0), item(uuid(2), 2, 0), item(uuid(3), 3, 0), item(uuid(4), 3, 1))

    val shrunk = detail.withDates(LocalDate.of(2026, 11, 30), 2)

    assertEquals(2, shrunk.plan.dayCount)
    assertEquals(LocalDate.of(2026, 11, 30), shrunk.plan.startDate)
    assertEquals(listOf(1L to 1, 2L to 2, 3L to 2, 4L to 2), shrunk.layout())
    assertEquals(listOf(0, 0, 1, 2), shrunk.items.map { it.position })
  }

  @Test
  fun withDayRemoved_movesTheRowsToTheEndOfThePreviousDay_andShiftsLaterDays() {
    val detail = plan(3, item(uuid(1), 1, 0), item(uuid(2), 2, 0), item(uuid(3), 2, 1), item(uuid(4), 3, 0))

    val removed = detail.withDayRemoved(2)

    assertEquals(2, removed.plan.dayCount)
    assertEquals(listOf(1L to 1, 2L to 1, 3L to 1, 4L to 2), removed.layout())
  }

  @Test
  fun withDayRemoved_firstDay_movesTheRowsToTheStartOfTheNextDay() {
    val detail = plan(3, item(uuid(1), 1, 0), item(uuid(2), 2, 0), item(uuid(3), 3, 0))

    val removed = detail.withDayRemoved(1)

    assertEquals(2, removed.plan.dayCount)
    assertEquals(listOf(1L to 1, 2L to 1, 3L to 2), removed.layout())
  }

  @Test
  fun withDayRemoved_dayTrip_isNotRemoved() {
    val detail = plan(1, item(uuid(1), 1, 0))

    assertEquals(detail, detail.withDayRemoved(1))
  }

  @Test
  fun withPlacesAdded_andMemo_goToTheEndOfTheDay() {
    var next = -1L
    val detail = plan(2, item(uuid(1), 1, 0), item(uuid(2), 2, 0))
      .withPlacesAdded(1, listOf(place(uuid(10)), place(uuid(11)))) { uuid(next--) }
      .withMemoAdded(1, "昼食", 720, " ", id = uuid(-9))

    assertEquals(listOf(1L to 1, -1L to 1, -2L to 1, -9L to 1, 2L to 2), detail.layout())
    val memo = detail.items.first { it.id == uuid(-9) }
    assertEquals(720, memo.plannedTime)
    assertEquals("空のメモは持たない", null, memo.note)
  }

  @Test
  fun withOrder_movesRowsAcrossDays() {
    val detail = plan(2, item(uuid(1), 1, 0), item(uuid(2), 1, 1), item(uuid(3), 2, 0))

    val reordered = detail.withOrder(listOf(uuid(1) to 1, uuid(3) to 1, uuid(2) to 2))

    assertEquals(listOf(1L to 1, 3L to 1, 2L to 2), reordered.layout())
  }

  @Test
  fun withItemRemoved_dropsOnlyThatRow_andUnknownIdChangesNothing() {
    val detail = plan(1, item(uuid(1), 1, 0), item(uuid(2), 1, 1), item(uuid(3), 1, 2))

    val removed = detail.withItemRemoved(uuid(2))
    assertEquals(listOf(uuid(1), uuid(3)), removed.items.map { it.id })
    assertEquals(listOf(0, 1), removed.items.map { it.position })

    assertSame(detail, detail.withItemRemoved(uuid(99)))
  }

  @Test
  fun withItemUpdated_keepsPlaceRowsNamedByThePlace_andDepartureIsArrivalPlusStay() {
    val detail = plan(1, item(uuid(1), 1, 0), item(uuid(2), 1, 1, placeId = null))
      .withItemUpdated(uuid(1), title = "無視される", plannedTime = 600, stayMinutes = 90, note = null)
      .withItemUpdated(uuid(2), title = "夕食", plannedTime = 1080, stayMinutes = 30, note = "予約")

    val (placeRow, memoRow) = detail.items
    assertEquals("場所1", placeRow.label)
    assertEquals(690, placeRow.plannedDeparture)
    assertEquals("夕食", memoRow.label)
    assertEquals("予定の行は滞在の目安を持たない", null, memoRow.stayMinutes)
  }

  @Test
  fun sameContentAs_ignoresIdsButNotOrder() {
    val a = plan(1, item(uuid(1), 1, 0), item(uuid(2), 1, 1))
    val sameButOtherIds = plan(1, item(uuid(1), 1, 0).copy(id = uuid(-5)), item(uuid(2), 1, 1).copy(id = uuid(-6)))
    val reordered = a.withOrder(listOf(uuid(2) to 1, uuid(1) to 1))

    assertTrue(a.sameContentAs(sameButOtherIds))
    assertFalse(a.sameContentAs(reordered))
    assertFalse(a.sameContentAs(a.withTitleAndNote("別の名前", null)))
  }

  // ---- ほかの画面での変化を当てる（→ docs/specs/plans.md の「計画で使っている場所」） ----

  @Test
  fun withSavedChanges_removesRowsDeletedOutside_andKeepsOtherEdits() {
    val before = plan(2, item(uuid(1), 1, 0), item(uuid(2), 1, 1))
    // 編集中: 名前を変え、メモを足した。
    val editing = before.withTitleAndNote("直した名前", null).withMemoAdded(2, "昼ごはん", null, null, uuid(50))
    // ほかの画面で場所 2 を消した。
    val after = plan(2, item(uuid(1), 1, 0))

    val rebased = editing.withSavedChanges(before, after)

    assertEquals("直した名前", rebased.plan.title)
    assertEquals(listOf(1L to 1, 50L to 2), rebased.layout())
  }

  @Test
  fun withSavedChanges_repointsMergedRows_includingUnsavedRowsOfThatPlace() {
    val before = plan(1, item(uuid(1), 1, 0))
    // 編集中に同じ場所 1 をもう 1 行足した（保存していない）。
    val editing = before.withPlacesAdded(1, listOf(place(uuid(1)))) { uuid(60) }
    // ほかの画面で場所 1 を場所 9 にまとめた。
    val after = plan(1, item(uuid(1), 1, 0, placeId = uuid(9)))

    val rebased = editing.withSavedChanges(before, after)

    assertEquals(listOf(uuid(9), uuid(9)), rebased.items.map { it.place?.placeId })
  }

  @Test
  fun withSavedChanges_addsBackRestoredRowsAtTheEndOfTheirDay() {
    val before = plan(2, item(uuid(1), 1, 0))
    val editing = before.withMemoAdded(1, "休憩", null, null, uuid(50))
    // 場所を消したのを取り消した（行が戻った）。
    val after = plan(2, item(uuid(2), 1, 0), item(uuid(1), 1, 1))

    val rebased = editing.withSavedChanges(before, after)

    assertEquals(listOf(1L to 1, 50L to 1, 2L to 1), rebased.layout())
  }

  @Test
  fun withSavedChanges_withoutRowChanges_returnsTheSame() {
    val before = plan(1, item(uuid(1), 1, 0))
    val editing = before.withTitleAndNote("直した名前", null)

    assertSame(editing, editing.withSavedChanges(before, before.withTitleAndNote("ほかの名前", null)))
  }

  @Test
  fun withSavedChanges_removesUnsavedRowsOfADeletedPlace() {
    val before = plan(1, item(uuid(1), 1, 0))
    // 編集中（または下書き）に同じ場所 1 をもう 1 行足した。下書きの行は id が保存済みと合わない。
    val editing = before.withPlacesAdded(1, listOf(place(uuid(1)))) { uuid(60) }
    // ほかの画面で場所 1 を消した。
    val after = plan(1)

    assertEquals(emptyList<Uuid>(), editing.withSavedChanges(before, after).items.map { it.id })
  }

  @Test
  fun withItemsOfPlacesRemoved_waitsForTheSavedChangeOnPlacesTheSavedPlanUses() {
    val saved = plan(1, item(uuid(1), 1, 0))
    // 場所 1（保存済みにある）と場所 3（足したばかり）を指す行。
    val detail = plan(1, item(uuid(1), 1, 0), item(uuid(2), 1, 1, placeId = uuid(1)), item(uuid(3), 1, 2))

    val cleaned = detail.withItemsOfPlacesRemoved(setOf(uuid(1), uuid(3)), saved)

    // 場所 1 はまとめた先へ付け替わるかもしれないので、保存済みの中身の変化を待つ。
    assertEquals(listOf(1L, 2L), cleaned.items.map { it.id.n })
  }
}
