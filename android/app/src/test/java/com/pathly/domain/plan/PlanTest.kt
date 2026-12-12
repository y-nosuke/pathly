package com.pathly.domain.plan

import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 計画の集約の決まり（→ docs/specs/plans.md の「保存と下書き」「計画の状態」・adr/0060）。 */
class PlanTest {

  private val planId = PlanId(1)

  @Test
  fun revise_shrinkingDays_movesTheDroppedDaysItemsToTheEndOfTheNewLastDay() {
    val plan = testPlan(content = testContent(dayCount = 3, items = listOf(testItem(1, 0, 10, id = 1), testItem(2, 0, 20, id = 2), testItem(3, 0, 30, id = 3), testItem(3, 1, title = "昼ごはん", id = 4))))

    plan.revise(plan.content.copy(dayCount = 2), link = emptyList(), unlink = emptyList(), now = pat(1))

    assertEquals(2, plan.content.dayCount)
    assertEquals("3 日目の行は 2 日目の末尾へ元の順で移る", listOf(1L to (1 to 0), 2L to (2 to 0), 3L to (2 to 1), 4L to (2 to 2)), plan.content.items.map { it.id to (it.dayIndex to it.position) })
  }

  @Test
  fun revise_keepsAtLeastOneDay_andRenumbersPositionsPerDay() {
    val plan = testPlan()

    plan.revise(testContent(dayCount = 0, items = listOf(testItem(1, 5, 10), testItem(1, 2, 20))), emptyList(), emptyList(), pat(1))

    assertEquals("日数は 1 以上", 1, plan.content.dayCount)
    assertEquals("順番で並べ、0 から振り直す", listOf(20L to 0, 10L to 1), plan.content.items.map { it.placeId!!.value to it.position })
  }

  @Test
  fun revise_alwaysEmitsPlanSaved_withTheStatusChangeOfThatSave() {
    val plan = testPlan()

    plan.revise(plan.content.copy(title = "江ノ島"), emptyList(), emptyList(), pat(1))
    assertEquals("中身が同じかは投影が見る。状態が変わらなければ変化は持たない", listOf(PlanSaved(planId, pat(1), null)), plan.pullEvents())

    plan.revise(plan.content, link = listOf(TrackId(7)), unlink = emptyList(), now = pat(2))
    assertEquals(listOf(PlanSaved(planId, pat(2), PlanStatusTransition(PlanStatus.TRAVELING, PlanStatusReason.LINKED, pat(2)))), plan.pullEvents())
    assertEquals(listOf(PlanTrack(TrackId(7), PlanTrackSource.MANUAL)), plan.tracks)

    plan.revise(plan.content, link = emptyList(), unlink = listOf(TrackId(7)), now = pat(3))
    assertEquals("すべて外れれば準備中", listOf(PlanSaved(planId, pat(3), PlanStatusTransition(PlanStatus.PLANNING, PlanStatusReason.UNLINKED, pat(3)))), plan.pullEvents())
  }

  @Test
  fun revise_doesNotChangeHowAnAlreadyLinkedTrackIsLinked() {
    val plan = testPlan(status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.START)))

    plan.revise(plan.content, link = listOf(TrackId(7)), unlink = emptyList(), now = pat(1))

    assertEquals(listOf(PlanTrack(TrackId(7), PlanTrackSource.START)), plan.tracks)
  }

  @Test
  fun doneAndCancelled_areNotChangedAutomatically() {
    val plan = testPlan(status = PlanStatus.DONE, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.START)))

    plan.unlinkTrack(TrackId(7), PlanStatusReason.TRACK_DELETED, pat(1))

    assertEquals("完了は自動では変えない（→ adr/0060）", PlanStatus.DONE, plan.status)
    assertTrue(plan.tracks.isEmpty())
    assertTrue(plan.pullEvents().isEmpty())
  }

  @Test
  fun unlinkTrack_ofTheLastTrack_returnsToPlanning_withTheReason() {
    val plan = testPlan(status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.START), PlanTrack(TrackId(8), PlanTrackSource.MANUAL)))

    plan.unlinkTrack(TrackId(7), PlanStatusReason.TRACK_DELETED, pat(1))
    assertEquals("経路が残っていれば旅行中のまま", PlanStatus.TRAVELING, plan.status)
    assertTrue(plan.pullEvents().isEmpty())

    plan.unlinkTrack(TrackId(8), PlanStatusReason.TRACK_DELETED, pat(2))
    assertEquals(PlanStatus.PLANNING, plan.status)
    assertEquals(pat(2), plan.statusChangedAt)
    assertEquals(listOf(PlanStatusChanged(planId, PlanStatusTransition(PlanStatus.PLANNING, PlanStatusReason.TRACK_DELETED, pat(2)))), plan.pullEvents())

    plan.unlinkTrack(TrackId(8), PlanStatusReason.TRACK_DELETED, pat(3))
    assertTrue("結び付いていなければ何もしない", plan.pullEvents().isEmpty())
  }

  @Test
  fun linkTrack_setsTheSource_andMovesToTraveling() {
    val plan = testPlan(tracks = listOf())

    plan.linkTrack(TrackId(7), PlanTrackSource.START, pat(1))

    assertEquals(PlanStatus.TRAVELING, plan.status)
    assertEquals(listOf(PlanStatusChanged(planId, PlanStatusTransition(PlanStatus.TRAVELING, PlanStatusReason.LINKED, pat(1)))), plan.pullEvents())

    plan.linkTrack(TrackId(7), PlanTrackSource.MANUAL, pat(2))
    assertEquals("もう結び付いていれば、結び付き方だけ変わる", listOf(PlanTrack(TrackId(7), PlanTrackSource.MANUAL)), plan.tracks)
    assertTrue(plan.pullEvents().isEmpty())
  }

  @Test
  fun finishAndUndo_manually() {
    val plan = testPlan(status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.START)))

    plan.finish(PlanStatus.CANCELLED, pat(1))
    assertEquals(PlanStatus.CANCELLED, plan.status)
    plan.finish(PlanStatus.DONE, pat(2))
    assertEquals("完了・中止の後は、もう手で付けない", PlanStatus.CANCELLED, plan.status)

    plan.undoFinish(pat(3))
    assertEquals("取り消すと自動の状態に戻る", PlanStatus.TRAVELING, plan.status)
    plan.undoFinish(pat(4))

    assertEquals(
      listOf(
        PlanStatusChanged(planId, PlanStatusTransition(PlanStatus.CANCELLED, PlanStatusReason.MANUAL, pat(1))),
        PlanStatusChanged(planId, PlanStatusTransition(PlanStatus.TRAVELING, PlanStatusReason.UNDO, pat(3))),
      ),
      plan.pullEvents(),
    )
  }

  @Test
  fun turnOffCompletionPrompt_emitsNothing() {
    val plan = testPlan()
    assertFalse(plan.completionPromptOff)

    plan.turnOffCompletionPrompt()

    assertTrue(plan.completionPromptOff)
    assertTrue(plan.pullEvents().isEmpty())
  }

  @Test
  fun create_isPlanning_withoutId() {
    val plan = Plan.create(testContent(dayCount = 0), pat(1))

    assertNull(plan.id)
    assertEquals(PlanStatus.PLANNING, plan.status)
    assertEquals(1, plan.content.dayCount)
    assertTrue(plan.pullEvents().isEmpty())
  }

  @Test
  fun `場所をまとめたら行を付け替え、理由付きで保存を知らせる（更新日時は変えない）`() {
    val plan = testPlan(content = testContent(items = listOf(testItem(1, 0, 10, id = 1), testItem(1, 1, 20, id = 2))))

    assertTrue(plan.repointPlace(PlaceId(10), PlaceId(30), pat(5)))

    assertEquals(listOf(PlaceId(30), PlaceId(20)), plan.content.items.map { it.placeId })
    assertEquals(listOf(1L, 2L), plan.content.items.map { it.id })
    assertEquals(P0, plan.updatedAt)
    assertEquals(listOf(PlanSaved(planId, pat(5), null, PlanVersionReason.PLACE_MERGED)), plan.pullEvents())
    assertFalse("使っていない場所なら何もしない", plan.repointPlace(PlaceId(99), PlaceId(30), pat(6)))
    assertTrue(plan.pullEvents().isEmpty())
  }

  @Test
  fun `場所を消したら行を消して詰め、理由付きで保存を知らせる`() {
    val plan = testPlan(content = testContent(items = listOf(testItem(1, 0, 10, id = 1), testItem(1, 1, 20, id = 2), testItem(1, 2, 10, id = 3))))

    assertTrue(plan.removePlace(PlaceId(10), pat(5)))

    assertEquals(listOf(2L), plan.content.items.map { it.id })
    assertEquals(listOf(0), plan.content.items.map { it.position })
    assertEquals(P0, plan.updatedAt)
    assertEquals(listOf(PlanSaved(planId, pat(5), null, PlanVersionReason.PLACE_DELETED)), plan.pullEvents())
    assertFalse(plan.removePlace(PlaceId(10), pat(6)))
  }
}
