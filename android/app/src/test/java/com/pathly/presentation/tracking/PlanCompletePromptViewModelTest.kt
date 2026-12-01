package com.pathly.presentation.tracking

import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanItem
import com.pathly.domain.model.PlanPlace
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanTrackLink
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.TrackStart
import com.pathly.domain.model.TrackVisit
import com.pathly.domain.repository.PlanRepository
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

/** 記録を止めたときに「完了にしますか？」と聞く（→ docs/specs/plans.md の「記録を止めたときに聞く」）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanCompletePromptViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val planRepository = mockk<PlanRepository>(relaxed = true)
  private val today = LocalDate.of(2026, 11, 30)
  private val trackPlans = MutableStateFlow<Map<Long, Pair<Long, String>>>(mapOf(40L to (1L to "鎌倉散歩")))
  private val starts = MutableStateFlow(listOf(TrackStart(40L, Date(0), isActive = true)))
  private val visits = MutableStateFlow(listOf(TrackVisit(40L, 1L)))

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    every { planRepository.observeTrackPlans() } returns trackPlans
    every { planRepository.observeTrackStarts() } returns starts
    every { planRepository.observeTrackVisits() } returns visits
    every { planRepository.observePlanTracks(1L) } returns MutableStateFlow(listOf(PlanTrackLink(40L, 1L, PlanTrackSource.START)))
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun place(id: Long, name: String) = PlanPlace(id, name, 35.0, 139.0)

  private fun item(id: Long, place: PlanPlace) = PlanItem(id, 1L, 1, id.toInt(), place, null, null, null, null)

  private fun planOn(start: LocalDate?, days: Int, vararg places: PlanPlace) = PlanDetail(
    Plan(1L, "鎌倉散歩", null, start, days, Date(0), Date(0), status = PlanStatus.TRAVELING),
    places.mapIndexed { i, p -> item(i + 1L, p) },
  )

  @Test
  fun asksAfterTheTrackIsClosed_withThePlacesNotVisited() = runTest(testDispatcher) {
    coEvery { planRepository.loadPlan(1L) } returns planOn(today, 1, place(1L, "鶴岡八幡宮"), place(2L, "報国寺"), place(3L, "長谷寺"))
    val vm = PlanCompletePromptViewModel(planRepository)

    vm.onTrackingStopped(40L) { today }
    runCurrent()
    assertNull("確定が終わって経路が閉じるまでは聞かない", vm.prompt.value)

    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    advanceUntilIdle()
    val prompt = vm.prompt.value!!
    assertEquals(3, prompt.placeCount)
    assertEquals(1, prompt.visitedCount)
    assertEquals(listOf("報国寺", "長谷寺"), prompt.unvisitedNames)

    vm.complete()
    advanceUntilIdle()
    assertNull(vm.prompt.value)
    coVerify { planRepository.setPlanStatus(1L, PlanStatus.DONE) }
  }

  @Test
  fun doesNotAsk_inTheMiddleOfATrip() = runTest(testDispatcher) {
    coEvery { planRepository.loadPlan(1L) } returns planOn(today, 3, place(1L, "鶴岡八幡宮"), place(2L, "報国寺"))
    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    val vm = PlanCompletePromptViewModel(planRepository)

    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()

    assertNull(vm.prompt.value)
  }

  @Test
  fun doesNotAsk_whenTheTrackIsNotLinked() = runTest(testDispatcher) {
    trackPlans.value = emptyMap()
    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    val vm = PlanCompletePromptViewModel(planRepository)

    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()

    assertNull(vm.prompt.value)
    coVerify(exactly = 0) { planRepository.loadPlan(any()) }
  }

  @Test
  fun keepGoing_closesWithoutChangingTheStatus() = runTest(testDispatcher) {
    coEvery { planRepository.loadPlan(1L) } returns planOn(null, 1, place(1L, "鶴岡八幡宮"))
    starts.value = listOf(TrackStart(40L, Date(0), isActive = false))
    val vm = PlanCompletePromptViewModel(planRepository)
    vm.onTrackingStopped(40L) { today }
    advanceUntilIdle()

    vm.dismiss()
    advanceUntilIdle()

    assertNull(vm.prompt.value)
    coVerify(exactly = 0) { planRepository.setPlanStatus(any(), any()) }
  }

  @Test
  fun summaryLines_listUpToFiveNames() {
    fun prompt(unvisited: List<String>, count: Int) = PlanCompletePrompt(1L, "鎌倉散歩", count, count - unvisited.size, unvisited)

    assertEquals(listOf("計画した場所にすべて行きました（3/3）"), completeSummaryLines(prompt(emptyList(), 3)))
    assertEquals(emptyList<String>(), completeSummaryLines(prompt(emptyList(), 0)))
    val names = (1..7).map { "場所$it" }
    assertEquals(
      listOf("行った 1/8", "行かなかった場所:", "・場所1", "・場所2", "・場所3", "・場所4", "・場所5", "ほか 2 件"),
      completeSummaryLines(prompt(names, 8)),
    )
  }
}
