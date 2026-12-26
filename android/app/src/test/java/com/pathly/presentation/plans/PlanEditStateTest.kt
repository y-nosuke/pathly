package com.pathly.presentation.plans

import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.StoredPlanDraft
import com.pathly.domain.query.newPlanDetail
import com.pathly.domain.query.withPlacesAdded
import com.pathly.domain.query.withTitle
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
  private val changed = base.withTitle("鎌倉と江の島")

  @Test
  fun newPlan_withoutChanges_hidesTheActions() {
    assertFalse(PlanEditState(PlanEditSnapshot(base), saved = null, persisted = PlanEditSnapshot(base)).showsEditActions)
  }

  @Test
  fun newPlan_withChanges_showsTheActions() {
    assertTrue(PlanEditState(PlanEditSnapshot(changed), saved = null, persisted = PlanEditSnapshot(base)).showsEditActions)
  }

  @Test
  fun newPlan_openedFromItsDraft_showsTheActions_soItCanBeSaved() {
    assertTrue(PlanEditState(PlanEditSnapshot(changed), saved = null, persisted = PlanEditSnapshot(changed), draftId = uuid(1)).showsEditActions)
  }

  @Test
  fun savedPlan_withoutChanges_hidesTheActions() {
    assertFalse(PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base)).showsEditActions)
  }

  @Test
  fun savedPlan_withChanges_showsTheActions() {
    assertTrue(PlanEditState(PlanEditSnapshot(changed), saved = base, persisted = PlanEditSnapshot(base)).showsEditActions)
  }

  @Test
  fun savedPlan_openedFromADraft_showsTheActions() {
    assertTrue(PlanEditState(PlanEditSnapshot(changed), saved = base, persisted = PlanEditSnapshot(changed), draftId = uuid(1)).showsEditActions)
  }

  @Test
  fun savedPlan_withTracksToUnlink_showsTheActions() {
    assertTrue(PlanEditState(PlanEditSnapshot(base, unlinkTrackIds = setOf(uuid(1))), saved = base, persisted = PlanEditSnapshot(base)).showsEditActions)
  }

  @Test
  fun savedPlan_withOnlyARedo_showsTheActions() {
    val undone = PlanEditState(PlanEditSnapshot(changed), saved = base, persisted = PlanEditSnapshot(base)).let { it.copy(current = PlanEditSnapshot(base), redoStack = listOf(it.current)) }
    assertFalse(undone.canSave)
    assertTrue(undone.showsEditActions)
  }

  @Test
  fun undo_keepsOnlyTheLatestOperationsUpToTheLimit() {
    var edit = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base))
    repeat(PlanEditState.UNDO_LIMIT + 5) { i -> edit = edit.edited(edit.current.copy(detail = base.withTitle("版 $i"))) }
    assertEquals(PlanEditState.UNDO_LIMIT, edit.undoStack.size)

    repeat(PlanEditState.UNDO_LIMIT) { edit = edit.undone() }
    assertFalse(edit.canUndo)
    // いちばん古い 5 つは捨てたので、最初の中身までは戻らない。
    assertEquals("版 4", edit.detail.plan.title)
  }

  private val place = PlanPlace(placeId = uuid(7), name = "古い名前", latitude = 35.0, longitude = 139.0)

  @Test
  fun changes_whileSaving_areIgnored() {
    val saving = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base)).withSaving(true)
    assertSame(saving, saving.contentChanged { it.withTitle("鎌倉と江の島") })
    assertSame(saving, saving.withTrackLinked(uuid(1), linked = true))
  }

  @Test
  fun undoAndRedo_whileSaving_areIgnored() {
    val edited = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base)).contentChanged { changed }
    val saving = edited.withSaving(true)
    assertSame(saving, saving.undone())
    val undone = edited.undone().withSaving(true)
    assertSame(undone, undone.redone())
  }

  @Test
  fun datesAndUnlinkingOutsideTracks_areOneOperation() {
    val edit = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base))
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
    val edit = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base))
      .withTrackLinked(uuid(3), linked = false)
      .withTrackLinked(uuid(3), linked = true)
    assertEquals(emptySet<Uuid>(), edit.unlinkTrackIds)
    assertEquals(emptySet<Uuid>(), edit.linkTrackIds)
    assertFalse(edit.canSave)
  }

  @Test
  fun changingOnlyTheLinks_isAChange_andUndoTakesItBack() {
    val opened = PlanEditState.ofSaved(base)
    listOf(true, false).forEach { linked ->
      val edit = opened.withTrackLinked(uuid(3), linked)
      assertTrue("linked = $linked", edit.hasUnsavedChanges)
      assertTrue("linked = $linked", edit.canSave)

      val back = edit.undone()
      assertEquals(opened.current, back.current)
      assertFalse("linked = $linked", back.hasUnsavedChanges)
      assertFalse("linked = $linked", back.canSave)
    }
  }

  /** 下書きに残した結び付きの予定が基準になる（開いただけでは変更なし。変えて戻せば、また変更なし）。 */
  @Test
  fun changingOnlyTheLinks_ofAnOpenedDraft_isComparedWithTheDraft() {
    val draft = StoredPlanDraft(draftId = uuid(5), detail = base, updatedAt = Date(10), unlinkTrackIds = setOf(uuid(3)), linkTrackIds = setOf(uuid(4)))
    val opened = PlanEditState.ofDraft(draft, saved = base)
    assertFalse(opened.hasUnsavedChanges)
    assertTrue("結び付きの予定だけの下書きも保存できる", opened.canSave)

    // 予定を打ち消す（外す予定の経路を結び付け直す・結び付ける予定の経路を外す）のも変更。
    listOf(opened.withTrackLinked(uuid(3), linked = true), opened.withTrackLinked(uuid(4), linked = false)).forEach { edit ->
      assertTrue(edit.hasUnsavedChanges)
      assertEquals(opened.current, edit.undone().current)
      assertFalse(edit.undone().hasUnsavedChanges)
    }
  }

  @Test
  fun freshPlaces_areNotCountedAsAnOperation() {
    val withPlace = base.withPlacesAdded(1, listOf(place)) { uuid(-1) }
    val edit = PlanEditState(PlanEditSnapshot(withPlace), saved = withPlace, persisted = PlanEditSnapshot(withPlace))
    val renamed = place.copy(name = "新しい名前")

    val fresh = edit.withFreshPlaces(mapOf(uuid(7) to renamed))
    assertEquals("新しい名前", fresh.detail.items.single().place?.name)
    assertFalse(fresh.canUndo)
    assertFalse(fresh.hasUnsavedChanges)
    assertSame(fresh, fresh.withFreshPlaces(mapOf(uuid(7) to renamed)))
  }

  @Test
  fun writingADraft_keepsEditsMadeWhileWriting() {
    val written = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base)).contentChanged { changed }
    val later = written.contentChanged { it.withTitle("さらに変えた") }

    val after = later.draftWritten(written.current, draftId = uuid(5), at = Date(10))
    assertEquals("さらに変えた", after.detail.plan.title)
    assertEquals("鎌倉と江の島", after.persisted.detail.plan.title)
    assertEquals(uuid(5), after.draftId)
    assertTrue("書いた後に続けた編集は、戻るときに聞く", after.hasUnsavedChanges)
  }

  @Test
  fun discardingTheDraft_returnsToTheSavedContent_orLeavesANewPlan() {
    val draft = StoredPlanDraft(draftId = uuid(5), detail = changed, updatedAt = Date(10), unlinkTrackIds = setOf(uuid(3)))
    val opened = PlanEditState.ofDraft(draft, saved = base)
    assertTrue(opened.hasEditsToReplace)
    assertEquals(setOf(uuid(3)), opened.persisted.unlinkTrackIds)

    val restored = opened.discarded()
    assertEquals(base, restored?.detail)
    assertEquals(null, restored?.draftId)
    assertNull("一度も保存していなければ画面を離れる", PlanEditState.ofDraft(draft, saved = null).discarded())
  }

  @Test
  fun aRemovedDay_isNoLongerSelectable() {
    val edit = PlanEditState(PlanEditSnapshot(base), saved = base, persisted = PlanEditSnapshot(base)).withDates(null, 2)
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

  // ---- ほかの画面で場所を消した・まとめた（→ docs/specs/plans.md の「計画で使っている場所」） ----

  private val placeA = PlanPlace(placeId = uuid(20), name = "A", latitude = 35.0, longitude = 139.0)
  private val placeB = PlanPlace(placeId = uuid(21), name = "B", latitude = 35.0, longitude = 139.0)
  private val withA = base.withPlacesAdded(1, listOf(placeA)) { uuid(30) }
  private val withAB = withA.withPlacesAdded(1, listOf(placeB)) { uuid(31) }
  private val withB = withAB.copy(items = withAB.items.filter { it.id == uuid(31) }).let { it.copy(items = it.items.map { item -> item.copy(position = 0) }) }

  @Test
  fun savedChanged_withoutEdits_takesTheNewSavedContent() {
    val edit = PlanEditState(PlanEditSnapshot(withAB), saved = withAB, persisted = PlanEditSnapshot(withAB)).withSavedChanged(withB)

    assertEquals(withB, edit.detail)
    assertEquals(withB, edit.saved)
    assertFalse(edit.hasUnsavedChanges)
    assertFalse(edit.canSave)
  }

  @Test
  fun savedChanged_whileEditing_keepsTheEditsAndDropsTheDeletedRow_alsoFromUndo() {
    val edit = PlanEditState(PlanEditSnapshot(withAB), saved = withAB, persisted = PlanEditSnapshot(withAB))
      .contentChanged { it.withTitle("鎌倉と江の島") }
      .withSavedChanged(withB)

    assertEquals("鎌倉と江の島", edit.detail.plan.title)
    assertEquals(listOf(uuid(31)), edit.detail.items.map { it.id })
    // 戻しても、消えた場所の行は戻らない（戻してから保存しても、もう無い場所を指さない）。
    assertEquals(listOf(uuid(31)), edit.undone().detail.items.map { it.id })
    assertTrue(edit.canSave)
  }

  @Test
  fun savedChanged_withADraft_keepsTheDraftAsLastWritten_soTheFixCanBeKept() {
    val edit = PlanEditState(PlanEditSnapshot(withAB), saved = withAB, persisted = PlanEditSnapshot(withAB), draftId = uuid(1)).withSavedChanged(withB)

    assertEquals(listOf(uuid(31)), edit.detail.items.map { it.id })
    assertEquals(withAB, edit.persisted.detail)
    assertTrue(edit.hasUnsavedChanges)
  }

  @Test
  fun savedChanged_forANewPlan_doesNothing() {
    val edit = PlanEditState(PlanEditSnapshot(withAB), saved = null, persisted = PlanEditSnapshot(base))
    assertSame(edit, edit.withSavedChanged(withB))
  }

  @Test
  fun placeMerged_whenThePlaceListArrivesFirst_stillRepointsTheUnsavedRow() {
    // 保存済みは A。編集中に A をもう 1 行足した。A を B にまとめ、場所の一覧（A が消えた）が先に届いた。
    val edit = PlanEditState(PlanEditSnapshot(withA), saved = withA, persisted = PlanEditSnapshot(withA))
      .contentChanged { it.withPlacesAdded(1, listOf(placeA)) { uuid(32) } }
      .withPlacesGone(setOf(placeA.placeId))
    val merged = withA.copy(items = withA.items.map { it.copy(place = placeB) })

    val after = edit.withSavedChanged(merged)

    assertEquals(listOf(placeB.placeId, placeB.placeId), after.detail.items.map { it.place?.placeId })
  }

  @Test
  fun placesGone_dropsUnsavedRowsOfThatPlace_butLeavesSavedRowsToTheSavedChange() {
    // 保存済みは A だけ。B は編集中に足した。
    val edit = PlanEditState(PlanEditSnapshot(withA), saved = withA, persisted = PlanEditSnapshot(withA)).contentChanged { withAB }

    val gone = edit.withPlacesGone(setOf(placeA.placeId, placeB.placeId))

    assertEquals(listOf(uuid(30)), gone.detail.items.map { it.id })
    assertSame(edit, edit.withPlacesGone(emptySet()))
  }
}
