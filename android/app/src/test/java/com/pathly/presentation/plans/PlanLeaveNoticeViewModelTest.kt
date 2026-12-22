package com.pathly.presentation.plans

import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

/** 計画の詳細を離れたときの一言（→ docs/specs/plans.md の「保存と下書き」）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanLeaveNoticeViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val planEdit = mockk<PlanEditUseCase>(relaxed = true)

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun discardingTheKeptDraft_deletesThatDraft() = runTest(testDispatcher) {
    val vm = PlanLeaveNoticeViewModel(planEdit)

    vm.draftKept("鎌倉", uuid(5))
    val notice = vm.notice.value as PlanLeaveNotice.DraftKept
    vm.act(notice)
    advanceUntilIdle()

    assertEquals("鎌倉", notice.title)
    coVerify { planEdit.deleteDraft(uuid(5)) }
  }

  @Test
  fun undoingTheDeletion_undoesWithTheToken() = runTest(testDispatcher) {
    coEvery { planEdit.undoDeletePlan(UndoToken(3)) } returns true
    val vm = PlanLeaveNoticeViewModel(planEdit)

    vm.deleted("鎌倉", UndoToken(3))
    vm.act(vm.notice.value!!)
    advanceUntilIdle()

    coVerify { planEdit.undoDeletePlan(UndoToken(3)) }
  }

  @Test
  fun theSameTitleTwice_isShownAgain_andShownClearsOnlyThatOne() {
    val vm = PlanLeaveNoticeViewModel(planEdit)

    vm.draftKept("鎌倉", uuid(5))
    val first = vm.notice.value!!
    vm.draftKept("鎌倉", uuid(5))
    val second = vm.notice.value!!
    assertNotEquals(first, second)

    vm.shown(first)
    assertEquals("新しい一言は残す", second, vm.notice.value)
    vm.shown(second)
    assertEquals(null, vm.notice.value)
  }

  @Test
  fun openingADetail_withdrawsTheDraftNotice_butKeepsTheDeletionUndo() {
    val vm = PlanLeaveNoticeViewModel(planEdit)

    vm.draftKept("鎌倉", uuid(5))
    vm.detailOpened()
    assertEquals("開いた詳細の下書きを消さないように引っ込める", null, vm.notice.value)

    vm.deleted("江の島", UndoToken(3))
    vm.detailOpened()
    assertNotEquals(null, vm.notice.value)
  }
}
