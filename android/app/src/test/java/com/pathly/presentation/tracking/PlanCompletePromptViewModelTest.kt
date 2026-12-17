package com.pathly.presentation.tracking

import com.pathly.data.tracking.TrackingController
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.FinishedRecording
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.testing.uuid
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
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

/** 記録を止めたときに「完了にしますか？」と聞く（→ docs/specs/plans.md の「完了にするか聞く」）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanCompletePromptViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val finished = MutableSharedFlow<FinishedRecording>(replay = 1)
  private val trackingController = mockk<TrackingController>(relaxed = true).also { every { it.finishedRecordings } returns finished }
  private val completion = mockk<PlanCompletionUseCase>(relaxed = true)
  private val prompt = PlanCompletePrompt(uuid(1), "鎌倉散歩", placeCount = 2, visitedCount = 1, unvisitedNames = listOf("報国寺"))

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun asksAfterTheRecordingIsFinished() = runTest(testDispatcher) {
    val vm = PlanCompletePromptViewModel(trackingController, completion)

    vm.onTrackingStopped(uuid(40))
    runCurrent()
    assertNull("記録を終える（確定して経路を閉じる）までは聞かない", vm.prompt.value)

    finished.emit(FinishedRecording(TrackId(uuid(40)), prompt))
    advanceUntilIdle()
    assertEquals(prompt, vm.prompt.value)

    vm.answer(complete = true, stopAsking = false)
    advanceUntilIdle()
    assertNull(vm.prompt.value)
    coVerify { completion.answer(uuid(1), complete = true, stopAsking = false) }
  }

  @Test
  fun ignoresAnotherTracksResult() = runTest(testDispatcher) {
    // 前に止めた経路の結果（最後の 1 件を持っている）では聞かない。
    finished.emit(FinishedRecording(TrackId(uuid(39)), prompt))
    val vm = PlanCompletePromptViewModel(trackingController, completion)

    vm.onTrackingStopped(uuid(40))
    advanceUntilIdle()

    assertNull(vm.prompt.value)
  }

  @Test
  fun doesNotAsk_whenNothingToAsk() = runTest(testDispatcher) {
    // 結び付いた計画が無い・聞く条件に当たらないなら、結果に聞く中身が無い。
    finished.emit(FinishedRecording(TrackId(uuid(40)), planCompletePrompt = null))
    val vm = PlanCompletePromptViewModel(trackingController, completion)

    vm.onTrackingStopped(uuid(40))
    advanceUntilIdle()

    assertNull(vm.prompt.value)
  }

  @Test
  fun show_asksWithTheGivenPrompt() = runTest(testDispatcher) {
    // 中断していた記録を「完了にする」ときは、終えた結果をそのまま渡す。
    val vm = PlanCompletePromptViewModel(trackingController, completion)

    vm.show(null)
    assertNull(vm.prompt.value)
    vm.show(prompt)
    assertEquals(prompt, vm.prompt.value)
  }

  @Test
  fun keepGoing_withoutStopAsking_writesNothing_andStopAskingIsKept() = runTest(testDispatcher) {
    val vm = PlanCompletePromptViewModel(trackingController, completion)
    vm.show(prompt)

    // 「まだ続ける」（もう聞かないに付けない）なら何も書かない。次に止めたときにまた聞く。
    vm.answer(complete = false, stopAsking = false)
    advanceUntilIdle()
    coVerify(exactly = 0) { completion.answer(any(), any(), any()) }

    // 「もう聞かない」に付けて「まだ続ける」なら、もう聞かないことだけ書く。
    vm.show(prompt)
    vm.answer(complete = false, stopAsking = true)
    advanceUntilIdle()
    coVerify { completion.answer(uuid(1), complete = false, stopAsking = true) }
  }
}
