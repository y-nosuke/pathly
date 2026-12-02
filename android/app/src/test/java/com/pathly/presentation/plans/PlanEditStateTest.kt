package com.pathly.presentation.plans

import com.pathly.domain.model.newPlanDetail
import com.pathly.domain.model.withTitleAndNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/** シートの下端の操作の行（戻す・進める・下書き・保存）を出すか、戻す・進めるの積み方（→ docs/specs/plans.md の「保存と下書き」）。 */
class PlanEditStateTest {
  private val base = newPlanDetail("鎌倉散歩", Date(0))
  private val changed = base.withTitleAndNote("鎌倉と江の島", null)

  @Test
  fun newPlan_withoutChanges_hidesTheActions() {
    assertFalse(PlanEditState(base, saved = null, persisted = base).showsEditActions)
  }

  @Test
  fun newPlan_withChanges_showsTheActions() {
    assertTrue(PlanEditState(changed, saved = null, persisted = base).showsEditActions)
  }

  @Test
  fun newPlan_openedFromItsDraft_showsTheActions_soItCanBeSaved() {
    assertTrue(PlanEditState(changed, saved = null, persisted = changed, draftId = 1).showsEditActions)
  }

  @Test
  fun savedPlan_withoutChanges_hidesTheActions() {
    assertFalse(PlanEditState(base, saved = base, persisted = base).showsEditActions)
  }

  @Test
  fun savedPlan_withChanges_showsTheActions() {
    assertTrue(PlanEditState(changed, saved = base, persisted = base).showsEditActions)
  }

  @Test
  fun savedPlan_openedFromADraft_showsTheActions() {
    assertTrue(PlanEditState(changed, saved = base, persisted = changed, draftId = 1).showsEditActions)
  }

  @Test
  fun savedPlan_withTracksToUnlink_showsTheActions() {
    assertTrue(PlanEditState(base, saved = base, persisted = base, unlinkTrackIds = setOf(1L)).showsEditActions)
  }

  @Test
  fun savedPlan_withOnlyARedo_showsTheActions() {
    val undone = PlanEditState(changed, saved = base, persisted = base).let { it.copy(detail = base, redoStack = listOf(it.snapshot)) }
    assertFalse(undone.canSave)
    assertTrue(undone.showsEditActions)
  }

  @Test
  fun undo_keepsOnlyTheLatestOperationsUpToTheLimit() {
    var edit = PlanEditState(base, saved = base, persisted = base)
    repeat(PlanEditState.UNDO_LIMIT + 5) { i -> edit = edit.edited(edit.snapshot.copy(detail = base.withTitleAndNote("版 $i", null))) }
    assertEquals(PlanEditState.UNDO_LIMIT, edit.undoStack.size)

    repeat(PlanEditState.UNDO_LIMIT) { edit = edit.undone() }
    assertFalse(edit.canUndo)
    // いちばん古い 5 つは捨てたので、最初の中身までは戻らない。
    assertEquals("版 4", edit.detail.plan.title)
  }
}
