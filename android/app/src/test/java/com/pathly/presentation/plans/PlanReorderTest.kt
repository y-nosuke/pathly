package com.pathly.presentation.plans

import com.pathly.presentation.plans.PlanSlotKey.Day
import com.pathly.presentation.plans.PlanSlotKey.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 計画の行の並べ替えの並び（→ docs/specs/plans.md の「並べ替え」・#288）。指への追従と端での送りはライブラリが受け持つ。 */
class PlanReorderTest {

  // 2 日 × 2 行。
  private val twoDays = listOf(Day(1), Row(11), Row(12), Day(2), Row(21), Row(22))

  private fun held(itemId: Long) = PlanReorderState().apply {
    sync(twoDays)
    start(itemId)
  }

  @Test
  fun passingTheDayHeader_movesTheRowToTheEndOfThePreviousDay() {
    val state = held(21)
    state.move(Row(21).key, Day(2).key)
    assertEquals(listOf(11L to 1, 12L to 1, 21L to 1, 22L to 2), state.drop(twoDays))
  }

  @Test
  fun passingTheNextDayHeader_movesTheRowToTheTopOfThatDay() {
    val state = held(12)
    state.move(Row(12).key, Day(2).key)
    assertEquals(listOf(Day(1), Row(11), Day(2), Row(12), Row(21), Row(22)), state.slots)
    assertEquals(listOf(11L to 1, 12L to 2, 21L to 2, 22L to 2), state.drop(twoDays))
  }

  @Test
  fun neverAboveTheFirstDayHeader() {
    val state = held(11)
    state.move(Row(11).key, Day(1).key)
    assertEquals(twoDays, state.slots)
    assertNull(state.drop(twoDays))
  }

  @Test
  fun droppingWhereItStarted_savesNothing() {
    val state = held(21)
    state.move(Row(21).key, Row(22).key)
    state.move(Row(21).key, Row(22).key)
    assertNull(state.drop(twoDays))
  }

  @Test
  fun moveWithoutHolding_doesNothing_andSyncWaitsForTheDrop() {
    val state = PlanReorderState().apply { sync(twoDays) }
    state.move(Row(21).key, Day(2).key)
    assertEquals(twoDays, state.slots)

    state.start(21)
    state.move(Row(21).key, Day(2).key)
    // 掴んでいる間に計画が保存し直されても、並びは入れ直さない。
    state.sync(twoDays)
    assertEquals(listOf(Day(1), Row(11), Row(12), Row(21), Day(2), Row(22)), state.slots)
  }

  @Test
  fun rowGoneWhileHeld_dropsWithoutSaving_andShowsThePlan() {
    val state = held(21)
    state.move(Row(21).key, Day(2).key)
    state.cancel(22, twoDays)
    assertEquals(21L, state.dragging)

    state.cancel(21, twoDays)
    assertNull(state.dragging)
    assertEquals(twoDays, state.slots)
    assertNull(state.drop(twoDays))
  }

  @Test
  fun edgeScroll_startsSlow_andSpeedsUpWhileHeld_thenStartsOverAfterAPause() {
    var now = 0L
    val acceleration = EdgeScrollAcceleration(clock = { now }, rampMillis = 1_000, maxFactor = 4f, gapMillis = 250)
    assertEquals(1f, acceleration.factor(), 0.001f)
    // 寄せている間は 100 ミリ秒ごとに呼ばれる。
    fun holdUntil(millis: Long): Float {
      var factor = 0f
      while (now < millis) {
        now += 100
        factor = acceleration.factor()
      }
      return factor
    }
    // 0.6 秒: 1 + 3 × 0.6²
    assertEquals(2.08f, holdUntil(600), 0.001f)
    assertEquals(4f, holdUntil(1_100), 0.001f)
    // 寄せるのをやめて、また寄せた。
    now = 2_000
    assertEquals(1f, acceleration.factor(), 0.001f)
  }

  @Test
  fun keepInsideList_stopsTheRowAtTheListEdges() {
    // 一覧は 100〜900。行の高さは 50。
    assertEquals(0f, keepInsideList(top = 400f, height = 50f, listTop = 100f, listBottom = 900f), 0f)
    assertEquals(30f, keepInsideList(top = 70f, height = 50f, listTop = 100f, listBottom = 900f), 0f)
    assertEquals(-20f, keepInsideList(top = 870f, height = 50f, listTop = 100f, listBottom = 900f), 0f)
  }
}
