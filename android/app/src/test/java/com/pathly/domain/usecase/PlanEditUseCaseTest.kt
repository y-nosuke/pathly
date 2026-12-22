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
import com.pathly.testing.uuid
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
import kotlin.uuid.Uuid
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
  private fun detail(planId: Uuid, title: String = "鎌倉", vararg placeIds: Uuid): PlanDetail = PlanDetail(
    PlanInfo(planId, title, null, null, 1, Date(0), Date(0)),
    placeIds.mapIndexed { i, p -> PlanItemView(uuid(-1L - i), planId, 1, i, PlanPlace(p, "場所$p", 35.0, 139.0), null, null, null, null) },
  )

  @Test
  fun savePlan_new_createsThePlanWithOneVersion_andDeletesItsDraft() = runTest {
    val draftId = useCase.saveDraft(null, detail(uuid(0), "鎌倉", uuid(10)))

    val planId = useCase.savePlan(detail(uuid(0), "鎌倉", uuid(10), uuid(20)), draftId)

    val plan = plans[planId]!!
    assertEquals(listOf(uuid(10), uuid(20)), plan.content.items.map { it.placeId!!.value })
    assertTrue("行には id が付く", plan.content.items.all { it.id != null })
    assertEquals(1, history.versionsOf(planId).size)
    assertTrue("保存したら下書きは消える", drafts.all.isEmpty())
  }

  @Test
  fun savePlan_ofADeletedPlan_failsWithoutCreatingAnother() = runTest {
    val failed = runCatching { useCase.savePlan(detail(uuid(3), "消した計画", uuid(10)), null) }

    assertTrue(failed.isFailure)
    assertTrue("別の id の計画を作らない", plans.all.isEmpty())
  }

  @Test
  fun savePlan_addsAVersionOnlyWhenTheContentChanged() = runTest {
    plans.put(testPlan(uuid(1), testContent(items = listOf(testItem(1, 0, uuid(10), id = uuid(5))))))

    useCase.savePlan(detail(uuid(1), "江ノ島", uuid(10)), null)
    assertEquals(1, history.versionsOf(uuid(1)).size)

    now = pat(20)
    useCase.savePlan(detail(uuid(1), "江ノ島", uuid(10)), null)
    assertEquals("中身が前の版と同じなら増えない", 1, history.versionsOf(uuid(1)).size)

    useCase.savePlan(detail(uuid(1), "江ノ島", uuid(10), uuid(20)), null)
    assertEquals(2, history.versionsOf(uuid(1)).size)
  }

  @Test
  fun savePlan_linkingATrackOfAnotherPlan_movesIt_andRecomputesBoth() = runTest {
    plans.put(testPlan(uuid(1), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(7)), PlanTrackSource.START))))
    plans.put(testPlan(uuid(2), testContent("江ノ島")))

    useCase.savePlan(detail(uuid(2), "江ノ島"), null, linkTrackIds = setOf(uuid(7)))

    assertEquals("元の計画から外れる", emptyList<PlanTrack>(), plans[uuid(1)]!!.tracks)
    assertEquals(PlanStatus.PLANNING, plans[uuid(1)]!!.status)
    assertEquals(listOf(PlanTrack(TrackId(uuid(7)), PlanTrackSource.MANUAL)), plans[uuid(2)]!!.tracks)
    assertEquals(PlanStatus.TRAVELING, plans[uuid(2)]!!.status)
    assertEquals(listOf(PlanStatusTransition(PlanStatus.PLANNING, PlanStatusReason.UNLINKED, pat(10))), history.statusChangesOf(uuid(1)).map { it.transition })
    val change = history.statusChangesOf(uuid(2)).single()
    assertEquals(PlanStatusTransition(PlanStatus.TRAVELING, PlanStatusReason.LINKED, pat(10)), change.transition)
    assertEquals("保存で変わった状態は、その保存でできた版にひも付く", history.versionsOf(uuid(2)).single().id, change.versionId)
  }

  @Test
  fun savePlan_dropsTracksDeletedAfterTheDraft() = runTest {
    plans.put(testPlan(uuid(1)))
    queries.existingTrackIds = setOf(TrackId(uuid(8)))

    useCase.savePlan(detail(uuid(1)), null, linkTrackIds = setOf(uuid(7), uuid(8)))

    assertEquals(listOf(TrackId(uuid(8))), plans[uuid(1)]!!.tracks.map { it.trackId })
  }

  @Test
  fun linkTrack_ofAnotherPlan_movesIt_andRecomputesBoth() = runTest {
    plans.put(testPlan(uuid(1), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(7)), PlanTrackSource.MANUAL))))
    plans.put(testPlan(uuid(2)))

    useCase.linkTrack(uuid(2), uuid(7), PlanTrackSource.START)

    assertEquals(PlanStatus.PLANNING, plans[uuid(1)]!!.status)
    assertEquals(listOf(PlanTrack(TrackId(uuid(7)), PlanTrackSource.START)), plans[uuid(2)]!!.tracks)
    assertEquals(PlanStatus.TRAVELING, plans[uuid(2)]!!.status)
    assertNull("保存の外の変化は版にひも付けない", history.statusChangesOf(uuid(2)).single().versionId)
  }

  @Test
  fun deletePlan_thenUndo_restoresDraftLinksVersionsAndStatusChanges() = runTest {
    plans.put(testPlan(uuid(1), testContent(items = listOf(testItem(1, 0, uuid(10), id = uuid(5))))))
    useCase.savePlan(detail(uuid(1), "鎌倉", uuid(10)), null, linkTrackIds = setOf(uuid(7)))
    useCase.saveDraft(null, detail(uuid(1), "江ノ島", uuid(10)))
    val before = plans[uuid(1)]!!
    val versions = history.versionsOf(uuid(1))
    val changes = history.statusChangesOf(uuid(1))
    assertEquals(1, changes.size)

    val token = useCase.deletePlan(uuid(1))

    assertNotNull(token)
    assertNull(plans[uuid(1)])
    assertTrue("下書きも一緒に消える", drafts.all.isEmpty())
    assertTrue(history.versionsOf(uuid(1)).isEmpty())

    assertTrue(useCase.undoDeletePlan(token!!))

    val restored = plans[uuid(1)]!!
    assertEquals(before.content, restored.content)
    assertEquals(before.tracks, restored.tracks)
    assertEquals(before.status, restored.status)
    assertEquals("江ノ島", drafts.all.single().content.title)
    assertEquals(PlanId(uuid(1)), drafts.all.single().planId)
    assertEquals(versions, history.versionsOf(uuid(1)))
    assertEquals(changes, history.statusChangesOf(uuid(1)))
    assertFalse("同じ番号で二度は戻さない", useCase.undoDeletePlan(token))
  }

  @Test
  fun deletePlan_ofAMissingPlan_returnsNoToken() = runTest {
    assertNull(useCase.deletePlan(uuid(9)))
  }

  @Test
  fun saveDraft_withAnIdNotWrittenYet_createsTheDraftWithThatId() = runTest {
    assertEquals(uuid(7), useCase.saveDraft(uuid(7), detail(uuid(0), "新しい計画")))
    assertEquals(uuid(7), useCase.saveDraft(uuid(7), detail(uuid(0), "鎌倉")))

    assertEquals("鎌倉", drafts.all.single().content.title)
  }

  @Test
  fun saveDraft_overwritesTheDraftOfTheSavedPlan() = runTest {
    plans.put(testPlan(uuid(1)))
    drafts.save(PlanDraft.create(PlanId(uuid(1)), testContent("古い"), emptySet(), emptySet(), pat(0)))

    val draftId = useCase.saveDraft(null, detail(uuid(1), "新しい"), unlinkTrackIds = setOf(uuid(3)), linkTrackIds = setOf(uuid(4)))

    val draft = drafts.all.single()
    assertEquals(draftId, draft.id!!.value)
    assertEquals("新しい", draft.content.title)
    assertEquals(setOf(TrackId(uuid(3))), draft.unlinkTrackIds)
    assertEquals(setOf(TrackId(uuid(4))), draft.linkTrackIds)

    useCase.deleteDraft(draftId)
    assertTrue(drafts.all.isEmpty())
  }

  @Test
  fun statusAndCompletionAnswer() = runTest {
    plans.put(testPlan(uuid(1), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(7)), PlanTrackSource.START))))

    useCase.answerCompletion(uuid(1), complete = true, stopAsking = true)
    assertEquals(PlanStatus.DONE, plans[uuid(1)]!!.status)
    assertTrue(plans[uuid(1)]!!.completionPromptOff)

    useCase.undoStatus(uuid(1))
    assertEquals(PlanStatus.TRAVELING, plans[uuid(1)]!!.status)
    useCase.setStatus(uuid(1), PlanStatus.CANCELLED)
    assertEquals(PlanStatus.CANCELLED, plans[uuid(1)]!!.status)
    assertEquals(listOf(PlanStatusReason.MANUAL, PlanStatusReason.UNDO, PlanStatusReason.MANUAL), history.statusChangesOf(uuid(1)).map { it.transition.reason })
  }

  private suspend fun FakePlanDraftRepository.save(draft: PlanDraft) {
    unitOfWork.run { save(this@save, draft) }
  }
}
