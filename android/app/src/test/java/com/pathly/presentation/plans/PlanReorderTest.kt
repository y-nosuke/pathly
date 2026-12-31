package com.pathly.presentation.plans

import com.pathly.presentation.common.EdgeScrollAcceleration
import com.pathly.presentation.plans.PlanSlotKey.Day
import com.pathly.presentation.plans.PlanSlotKey.Row
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

/** 計画の行の並べ替えの並び（→ docs/specs/plans.md の「並べ替え」・#288）。指への追従と端での送りはライブラリが受け持つ。 */
class PlanReorderTest {

  // 2 日 × 2 行。
  private val twoDays = listOf(Day(1), Row(uuid(11)), Row(uuid(12)), Day(2), Row(uuid(21)), Row(uuid(22)))

  private fun held(itemId: Uuid) = PlanReorderState().apply {
    sync(twoDays)
    start(itemId)
  }

  @Test
  fun passingTheDayHeader_movesTheRowToTheEndOfThePreviousDay() {
    val state = held(uuid(21))
    state.move(Row(uuid(21)).key, Day(2).key)
    assertEquals(listOf(uuid(11) to 1, uuid(12) to 1, uuid(21) to 1, uuid(22) to 2), state.drop(twoDays))
  }

  @Test
  fun passingTheNextDayHeader_movesTheRowToTheTopOfThatDay() {
    val state = held(uuid(12))
    state.move(Row(uuid(12)).key, Day(2).key)
    assertEquals(listOf(Day(1), Row(uuid(11)), Day(2), Row(uuid(12)), Row(uuid(21)), Row(uuid(22))), state.slots)
    assertEquals(listOf(uuid(11) to 1, uuid(12) to 2, uuid(21) to 2, uuid(22) to 2), state.drop(twoDays))
  }

  @Test
  fun neverAboveTheFirstDayHeader() {
    val state = held(uuid(11))
    state.move(Row(uuid(11)).key, Day(1).key)
    assertEquals(twoDays, state.slots)
    assertNull(state.drop(twoDays))
  }

  @Test
  fun droppingWhereItStarted_savesNothing() {
    val state = held(uuid(21))
    state.move(Row(uuid(21)).key, Row(uuid(22)).key)
    state.move(Row(uuid(21)).key, Row(uuid(22)).key)
    assertNull(state.drop(twoDays))
  }

  @Test
  fun moveWithoutHolding_doesNothing_andSyncWaitsForTheDrop() {
    val state = PlanReorderState().apply { sync(twoDays) }
    state.move(Row(uuid(21)).key, Day(2).key)
    assertEquals(twoDays, state.slots)

    state.start(uuid(21))
    state.move(Row(uuid(21)).key, Day(2).key)
    // 掴んでいる間に計画が保存し直されても、並びは入れ直さない。
    state.sync(twoDays)
    assertEquals(listOf(Day(1), Row(uuid(11)), Row(uuid(12)), Row(uuid(21)), Day(2), Row(uuid(22))), state.slots)
  }

  @Test
  fun rowGoneWhileHeld_dropsWithoutSaving_andShowsThePlan() {
    val state = held(uuid(21))
    state.move(Row(uuid(21)).key, Day(2).key)
    state.cancel(uuid(22), twoDays)
    assertEquals(uuid(21), state.dragging)

    state.cancel(uuid(21), twoDays)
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
}
