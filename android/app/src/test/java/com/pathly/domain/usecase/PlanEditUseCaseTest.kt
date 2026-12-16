package com.pathly.domain.usecase

import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanHistoryWriter
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.plan.PlanDraft
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanStatusTransition
import com.pathly.domain.plan.PlanTrack
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.plan.pat
import com.pathly.domain.plan.testContent
import com.pathly.domain.plan.testItem
import com.pathly.domain.plan.testPlan
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.testUnitOfWork
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import com.pathly.domain.query.PlanView as PlanInfo
/** 計画を書く手順（保存・下書き・消す・取り消す・状態・結び付け → docs/specs/plans.md）。版と状態の変化は投影が書く。 */
class PlanEditUseCaseTest {

  private val plans = FakePlanRepository()
  private val drafts = FakePlanDraftRepository()
  private val queries = FakePlanLinkQueries(plans, drafts)
  private val history = FakePlanHistoryWriter(plans).also { plans.onDelete = it::cascadeDelete }
  private var now: Instant = pat(10)
  private val clock = object : Clock() {
    override fun getZone() = ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId?) = this
    override fun instant(): Instant = now
  }
  private val unitOfWork: UnitOfWork = testUnitOfWork(PlanHistoryProjection(history))
  private val useCase = PlanEditUseCase(unitOfWork, plans, drafts, queries, history, clock)

  /** 画面の写し（場所の行は [placeIds] の順に 1 日目へ。行の id は画面の仮の id）。 */
  private fun detail(planId: Long, title: String = "鎌倉", vararg placeIds: Long): PlanDetail = PlanDetail(
    PlanInfo(planId, title, null, null, 1, Date(0), Date(0)),
    placeIds.mapIndexed { i, p -> PlanItemView(-1L - i, planId, 1, i, PlanPlace(p, "場所$p", 35.0, 139.0), null, null, null, null) },
  )

  @Test
  fun savePlan_new_createsThePlanWithOneVersion_andDeletesItsDraft() = runTest {
    val draftId = useCase.saveDraft(null, detail(0, "鎌倉", 10))

    val planId = useCase.savePlan(detail(0, "鎌倉", 10, 20), draftId)

    val plan = plans[planId]!!
    assertEquals(listOf(10L, 20L), plan.content.items.map { it.placeId!!.value })
    assertTrue("行には id が付く", plan.content.items.all { it.id != null })
    assertEquals(1, history.versionsOf(planId).size)
    assertTrue("保存したら下書きは消える", drafts.all.isEmpty())
  }

  @Test
  fun savePlan_ofADeletedPlan_failsWithoutCreatingAnother() = runTest {
    val failed = runCatching { useCase.savePlan(detail(3, "消した計画", 10), null) }

    assertTrue(failed.isFailure)
    assertTrue("別の id の計画を作らない", plans.all.isEmpty())
  }

  @Test
  fun savePlan_addsAVersionOnlyWhenTheContentChanged() = runTest {
    plans.put(testPlan(1, testContent(items = listOf(testItem(1, 0, 10, id = 5)))))

    useCase.savePlan(detail(1, "江ノ島", 10), null)
    assertEquals(1, history.versionsOf(1).size)

    now = pat(20)
    useCase.savePlan(detail(1, "江ノ島", 10), null)
    assertEquals("中身が前の版と同じなら増えない", 1, history.versionsOf(1).size)

    useCase.savePlan(detail(1, "江ノ島", 10, 20), null)
    assertEquals(2, history.versionsOf(1).size)
  }

  @Test
  fun savePlan_linkingATrackOfAnotherPlan_movesIt_andRecomputesBoth() = runTest {
    plans.put(testPlan(1, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.START))))
    plans.put(testPlan(2, testContent("江ノ島")))

    useCase.savePlan(detail(2, "江ノ島"), null, linkTrackIds = setOf(7L))

    assertEquals("元の計画から外れる", emptyList<PlanTrack>(), plans[1]!!.tracks)
    assertEquals(PlanStatus.PLANNING, plans[1]!!.status)
    assertEquals(listOf(PlanTrack(TrackId(7), PlanTrackSource.MANUAL)), plans[2]!!.tracks)
    assertEquals(PlanStatus.TRAVELING, plans[2]!!.status)
    assertEquals(listOf(PlanStatusTransition(PlanStatus.PLANNING, PlanStatusReason.UNLINKED, pat(10))), history.statusChangesOf(1).map { it.transition })
    val change = history.statusChangesOf(2).single()
    assertEquals(PlanStatusTransition(PlanStatus.TRAVELING, PlanStatusReason.LINKED, pat(10)), change.transition)
    assertEquals("保存で変わった状態は、その保存でできた版にひも付く", history.versionsOf(2).single().id, change.versionId)
  }

  @Test
  fun savePlan_dropsTracksDeletedAfterTheDraft() = runTest {
    plans.put(testPlan(1))
    queries.existingTrackIds = setOf(TrackId(8))

    useCase.savePlan(detail(1), null, linkTrackIds = setOf(7L, 8L))

    assertEquals(listOf(TrackId(8)), plans[1]!!.tracks.map { it.trackId })
  }

  @Test
  fun linkTrack_ofAnotherPlan_movesIt_andRecomputesBoth() = runTest {
    plans.put(testPlan(1, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.MANUAL))))
    plans.put(testPlan(2))

    useCase.linkTrack(2L, 7L, PlanTrackSource.START)

    assertEquals(PlanStatus.PLANNING, plans[1]!!.status)
    assertEquals(listOf(PlanTrack(TrackId(7), PlanTrackSource.START)), plans[2]!!.tracks)
    assertEquals(PlanStatus.TRAVELING, plans[2]!!.status)
    assertNull("保存の外の変化は版にひも付けない", history.statusChangesOf(2).single().versionId)
  }

  @Test
  fun deletePlan_thenUndo_restoresDraftLinksVersionsAndStatusChanges() = runTest {
    plans.put(testPlan(1, testContent(items = listOf(testItem(1, 0, 10, id = 5)))))
    useCase.savePlan(detail(1, "鎌倉", 10), null, linkTrackIds = setOf(7L))
    useCase.saveDraft(null, detail(1, "江ノ島", 10))
    val before = plans[1]!!
    val versions = history.versionsOf(1)
    val changes = history.statusChangesOf(1)
    assertEquals(1, changes.size)

    val token = useCase.deletePlan(1L)

    assertNotNull(token)
    assertNull(plans[1])
    assertTrue("下書きも一緒に消える", drafts.all.isEmpty())
    assertTrue(history.versionsOf(1).isEmpty())

    assertTrue(useCase.undoDeletePlan(token!!))

    val restored = plans[1]!!
    assertEquals(before.content, restored.content)
    assertEquals(before.tracks, restored.tracks)
    assertEquals(before.status, restored.status)
    assertEquals("江ノ島", drafts.all.single().content.title)
    assertEquals(PlanId(1), drafts.all.single().planId)
    assertEquals(versions, history.versionsOf(1))
    assertEquals(changes, history.statusChangesOf(1))
    assertFalse("同じ番号で二度は戻さない", useCase.undoDeletePlan(token))
  }

  @Test
  fun deletePlan_ofAMissingPlan_returnsNoToken() = runTest {
    assertNull(useCase.deletePlan(9L))
  }

  @Test
  fun saveDraft_overwritesTheDraftOfTheSavedPlan() = runTest {
    plans.put(testPlan(1))
    drafts.save(PlanDraft.create(PlanId(1), testContent("古い"), emptySet(), emptySet(), pat(0)))

    val draftId = useCase.saveDraft(null, detail(1, "新しい"), unlinkTrackIds = setOf(3L), linkTrackIds = setOf(4L))

    val draft = drafts.all.single()
    assertEquals(draftId, draft.id!!.value)
    assertEquals("新しい", draft.content.title)
    assertEquals(setOf(TrackId(3)), draft.unlinkTrackIds)
    assertEquals(setOf(TrackId(4)), draft.linkTrackIds)

    useCase.deleteDraft(draftId)
    assertTrue(drafts.all.isEmpty())
  }

  @Test
  fun statusAndCompletionAnswer() = runTest {
    plans.put(testPlan(1, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(7), PlanTrackSource.START))))

    useCase.answerCompletion(1L, complete = true, stopAsking = true)
    assertEquals(PlanStatus.DONE, plans[1]!!.status)
    assertTrue(plans[1]!!.completionPromptOff)

    useCase.undoStatus(1L)
    assertEquals(PlanStatus.TRAVELING, plans[1]!!.status)
    useCase.setStatus(1L, PlanStatus.CANCELLED)
    assertEquals(PlanStatus.CANCELLED, plans[1]!!.status)
    assertEquals(listOf(PlanStatusReason.MANUAL, PlanStatusReason.UNDO, PlanStatusReason.MANUAL), history.statusChangesOf(1).map { it.transition.reason })
  }

  private suspend fun FakePlanDraftRepository.save(draft: PlanDraft) {
    unitOfWork.run { save(this@save, draft) }
  }
}
