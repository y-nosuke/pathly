package com.pathly.domain.usecase

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanTrackLink
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.TrackStart
import com.pathly.domain.query.TrackVisit
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.Date

/** 記録を止めたとき・保存したときに「完了にしますか？」を聞くか（→ docs/specs/plans.md の「完了にするか聞く」）。 */
class PlanCompletionUseCaseTest {

  private val today = LocalDate.now()
  private val repository = mockk<PlanQueries>(relaxed = true)
  private val visits = MutableStateFlow<List<TrackVisit>>(emptyList())
  private val starts = MutableStateFlow(listOf(TrackStart(7L, Date(), isActive = false)))
  private val planEdit = mockk<PlanEditUseCase>(relaxed = true)
  private val useCase = PlanCompletionUseCase(repository, planEdit)

  private fun item(id: Long, placeId: Long, name: String) = PlanItemView(id, 1L, 1, id.toInt(), PlanPlace(placeId, name, 35.0, 139.0), null, null, null, null)

  // 3 日の旅行の 1 日目（最後の日ではない）。場所は 2 つ。
  private var plan = PlanView(1L, "鎌倉", null, today, 3, Date(0), Date(0), status = PlanStatus.TRAVELING)
  private var items = listOf(item(1L, 5L, "鶴岡八幡宮"), item(2L, 6L, "長谷寺"))

  @Before
  fun setup() {
    coEvery { repository.loadPlan(1L) } answers { PlanDetail(plan, items) }
    every { repository.observePlanTracks(1L) } returns MutableStateFlow(listOf(PlanTrackLink(trackId = 7L, planId = 1L, source = PlanTrackSource.START)))
    every { repository.observeTrackStarts() } returns starts
    every { repository.observeTrackVisits() } returns visits
  }

  @Test
  fun onStop_asksEveryTimeTheConditionIsMet() = runTest {
    assertNull("1 日目で場所が残っていれば聞かない", useCase.checkOnStop(1L, today))

    plan = plan.copy(startDate = today.minusDays(2))
    val prompt = useCase.checkOnStop(1L, today)
    assertNotNull("最後の日なら、場所が残っていても聞く", prompt)
    assertEquals(listOf("鶴岡八幡宮", "長谷寺"), prompt!!.unvisitedNames)
    assertNotNull("もう一度止めても、また聞く", useCase.checkOnStop(1L, today))

    plan = plan.copy(completionPromptOff = true)
    assertNull("もう聞かないにした計画は聞かない", useCase.checkOnStop(1L, today))
  }

  @Test
  fun onSave_asksOnlyWhenAConditionIsNewlyMet() = runTest {
    // 最後の日で、場所が残っている（記録を止めたときに［まだ続ける］と答えた後）。
    plan = plan.copy(startDate = today.minusDays(2))
    val before = useCase.before(1L, today)
    assertNull("名前やメモだけの保存では聞かない", useCase.checkOnSave(1L, before, today))

    // 行かなかった場所を外して保存すると、すべて訪れたに新しく当たる。
    visits.value = listOf(TrackVisit(7L, 5L))
    items = items.take(1)
    val prompt = useCase.checkOnSave(1L, before, today)
    assertNotNull(prompt)
    assertEquals(1, prompt!!.visitedCount)

    // 同じ状態でもう一度保存しても聞かない。
    assertNull(useCase.checkOnSave(1L, useCase.before(1L, today), today))
  }

  @Test
  fun onSave_ofAPlanThatWasNotACandidate_asksWhenAConditionIsMet() = runTest {
    // 準備中（保存の前は候補でない）→ 経路を結び付けて旅行中に。場所が無いので、すべて訪れたに当たる。
    items = emptyList()
    plan = plan.copy(status = PlanStatus.PLANNING)
    val before = useCase.before(1L, today)
    assertNull(before)
    plan = plan.copy(status = PlanStatus.TRAVELING)
    assertNotNull(useCase.checkOnSave(1L, before, today))
    assertNull("一度も保存していない計画は保存の前の条件を読まない", useCase.before(0L, today))
  }

  @Test
  fun answer_completesAndOrStopsAsking() = runTest {
    useCase.answer(1L, complete = true, stopAsking = false)
    coVerify { planEdit.answerCompletion(1L, complete = true, stopAsking = false) }
    useCase.answer(1L, complete = false, stopAsking = true)
    coVerify { planEdit.answerCompletion(1L, complete = false, stopAsking = true) }
  }
}
