package com.pathly.presentation.plans

import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.StoredPlanDraft
import com.pathly.domain.query.newPlanDetail
import com.pathly.domain.query.withPlacesAdded
import com.pathly.domain.query.withTitleAndNote
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/**
 * シートの下端の操作の行（戻す・進める・下書き・保存）を出すか、戻す・進めるの積み方、編集の決まり
 * （→ docs/specs/plans.md の「保存と下書き」「一つ戻す・進める」「版を見る」）。ViewModel を通さずに確かめる。
 */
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
    assertTrue(PlanEditState(changed, saved = null, persisted = changed, draftId = uuid(1)).showsEditActions)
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
    assertTrue(PlanEditState(changed, saved = base, persisted = changed, draftId = uuid(1)).showsEditActions)
  }

  @Test
  fun savedPlan_withTracksToUnlink_showsTheActions() {
    assertTrue(PlanEditState(base, saved = base, persisted = base, unlinkTrackIds = setOf(uuid(1))).showsEditActions)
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

  private val place = PlanPlace(placeId = uuid(7), name = "古い名前", latitude = 35.0, longitude = 139.0)

  @Test
  fun changes_whileSaving_areIgnored() {
    val saving = PlanEditState(base, saved = base, persisted = base).withSaving(true)
    assertSame(saving, saving.contentChanged { it.withTitleAndNote("鎌倉と江の島", null) })
    assertSame(saving, saving.withTrackLinked(uuid(1), linked = true))
  }

  @Test
  fun undoAndRedo_whileSaving_areIgnored() {
    val edited = PlanEditState(base, saved = base, persisted = base).contentChanged { changed }
    val saving = edited.withSaving(true)
    assertSame(saving, saving.undone())
    val undone = edited.undone().withSaving(true)
    assertSame(undone, undone.redone())
  }

  @Test
  fun datesAndUnlinkingOutsideTracks_areOneOperation() {
    val edit = PlanEditState(base, saved = base, persisted = base)
      .withDates(LocalDate.of(2026, 5, 1), 2, unlinkTrackIds = listOf(uuid(3), uuid(4)))
    assertEquals(2, edit.detail.plan.dayCount)
    assertEquals(setOf(uuid(3), uuid(4)), edit.unlinkTrackIds)
    assertEquals(1, edit.undoStack.size)

    val back = edit.undone()
    assertEquals(1, back.detail.plan.dayCount)
    assertEquals(emptySet<Uuid>(), back.unlinkTrackIds)
  }

  @Test
  fun linkingATrackToBeUnlinked_onlyCancelsTheUnlink() {
    val edit = PlanEditState(base, saved = base, persisted = base)
      .withTrackLinked(uuid(3), linked = false)
      .withTrackLinked(uuid(3), linked = true)
    assertEquals(emptySet<Uuid>(), edit.unlinkTrackIds)
    assertEquals(emptySet<Uuid>(), edit.linkTrackIds)
    assertFalse(edit.canSave)
  }

  @Test
  fun freshPlaces_areNotCountedAsAnOperation() {
    val withPlace = base.withPlacesAdded(1, listOf(place)) { uuid(-1) }
    val edit = PlanEditState(withPlace, saved = withPlace, persisted = withPlace)
    val renamed = place.copy(name = "新しい名前")

    val fresh = edit.withFreshPlaces(mapOf(uuid(7) to renamed))
    assertEquals("新しい名前", fresh.detail.items.single().place?.name)
    assertFalse(fresh.canUndo)
    assertFalse(fresh.hasUnsavedChanges)
    assertSame(fresh, fresh.withFreshPlaces(mapOf(uuid(7) to renamed)))
  }

  @Test
  fun writingADraft_keepsEditsMadeWhileWriting() {
    val written = PlanEditState(base, saved = base, persisted = base).contentChanged { changed }
    val later = written.contentChanged { it.withTitleAndNote("さらに変えた", null) }

    val after = later.draftWritten(written.snapshot, draftId = uuid(5), at = Date(10))
    assertEquals("さらに変えた", after.detail.plan.title)
    assertEquals("鎌倉と江の島", after.persisted.plan.title)
    assertEquals(uuid(5), after.draftId)
    assertTrue("書いた後に続けた編集は、戻るときに聞く", after.hasUnsavedChanges)
  }

  @Test
  fun discardingTheDraft_returnsToTheSavedContent_orLeavesANewPlan() {
    val draft = StoredPlanDraft(draftId = uuid(5), detail = changed, updatedAt = Date(10), unlinkTrackIds = setOf(uuid(3)))
    val opened = PlanEditState.ofDraft(draft, saved = base)
    assertTrue(opened.hasEditsToReplace)
    assertEquals(setOf(uuid(3)), opened.persistedUnlinkTrackIds)

    val restored = opened.discarded()
    assertEquals(base, restored?.detail)
    assertEquals(null, restored?.draftId)
    assertNull("一度も保存していなければ画面を離れる", PlanEditState.ofDraft(draft, saved = null).discarded())
  }

  @Test
  fun aRemovedDay_isNoLongerSelectable() {
    val edit = PlanEditState(base, saved = base, persisted = base).withDates(null, 2)
    assertEquals(2, edit.dayStillThere(2))
    assertNull(edit.dayStillThere(3))
    assertNull(edit.dayStillThere(null))
  }

  @Test
  fun loadingAVersion_dropsRowsOfRemovedPlaces_andUsesTheCurrentPlaceNames() {
    val gone = PlanPlace(placeId = uuid(8), name = "消した場所", latitude = 35.0, longitude = 139.0)
    val version = changed.withPlacesAdded(1, listOf(place, gone)) { uuid(1) }
    var id = -10L
    val (loaded, dropped) = base.withVersionContent(version, mapOf(uuid(7) to place.copy(name = "今の名前")), newItemId = { uuid(id--) })
    assertEquals("鎌倉と江の島", loaded.plan.title)
    assertEquals(1, dropped)
    assertEquals(listOf("今の名前"), loaded.items.map { it.place?.name })
    assertEquals(listOf(uuid(-10)), loaded.items.map { it.id })
  }
}
