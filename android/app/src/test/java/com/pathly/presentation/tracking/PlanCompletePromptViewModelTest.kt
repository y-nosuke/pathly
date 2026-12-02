package com.pathly.presentation.tracking

import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.model.TrackStart
import com.pathly.domain.repository.PlanRepository
import com.pathly.domain.usecase.PlanCompletionUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.Date

/** 記録を止めたときに「完了にしますか？」と聞く（→ docs/specs/plans.md の「完了にするか聞く」）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanCompletePromptViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val planRepository = mockk<PlanRepository>(relaxed = true)
  private val completion = mockk<PlanCompletionUseCase>(relaxed = true)
  private val today = LocalDate.of(2026, 11, 30)
  private val trackPlans = MutableStateFlow<Map<Long, Pair<Long, String>>>(mapOf(40L to (1L to "鎌倉散歩")))
  private val starts = MutableStateFlow(listOf(TrackStart(40L, Date(0), isActive = true)))
  private val prompt = PlanCompletePrompt(1L, "鎌倉散歩", placeCount = 2, visitedCount = 1, unvisitedNames = listOf("報国寺"))

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    every { planRepository.observeTrackPlans() } returns trackPlans
    every { planRepository.observeTrackStarts() } returns starts
    coEvery { completion.checkOnStop(1L, today) } returns prompt
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun asksAfterTheTrackIsClosed() = runTest(testDispatcher) {
    val vm = PlanCompletePromptViewModel(planRepository, completion)

    vm.onTrackingStopped(40L) { today }
    runCurrent()
    assertNull("確定が終わって経路が閉じるまでは聞かない", vm.prompt.value)

    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    advanceUntilIdle()
    assertEquals(prompt, vm.prompt.value)

    vm.answer(complete = true, stopAsking = false)
    advanceUntilIdle()
    assertNull(vm.prompt.value)
    coVerify { completion.answer(1L, complete = true, stopAsking = false) }
  }

  @Test
  fun doesNotAsk_whenTheConditionIsNotMet() = runTest(testDispatcher) {
    coEvery { completion.checkOnStop(1L, today) } returns null
    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    val vm = PlanCompletePromptViewModel(planRepository, completion)

    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()

    assertNull(vm.prompt.value)
  }

  @Test
  fun doesNotAsk_whenTheTrackIsNotLinked() = runTest(testDispatcher) {
    trackPlans.value = emptyMap()
    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    val vm = PlanCompletePromptViewModel(planRepository, completion)

    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()

    assertNull(vm.prompt.value)
    coVerify(exactly = 0) { completion.checkOnStop(any(), any()) }
  }

  @Test
  fun keepGoing_withoutStopAsking_writesNothing_andStopAskingIsKept() = runTest(testDispatcher) {
    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    val vm = PlanCompletePromptViewModel(planRepository, completion)
    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()

    // 「まだ続ける」（もう聞かないに付けない）なら何も書かない。次に止めたときにまた聞く。
    vm.answer(complete = false, stopAsking = false)
    advanceUntilIdle()
    coVerify(exactly = 0) { completion.answer(any(), any(), any()) }

    // 「もう聞かない」に付けて「まだ続ける」なら、もう聞かないことだけ書く。
    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()
    vm.answer(complete = false, stopAsking = true)
    advanceUntilIdle()
    coVerify { completion.answer(1L, complete = false, stopAsking = true) }
  }
}
