package com.pathly.domain.usecase

import com.pathly.domain.plan.Plan
import com.pathly.domain.plan.PlanContent
import com.pathly.domain.plan.PlanDraft
import com.pathly.domain.plan.PlanDraftRepository
import com.pathly.domain.plan.PlanHistoryWriter
import com.pathly.domain.plan.PlanItem
import com.pathly.domain.plan.PlanRepository
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.query.normalized
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.util.Logger
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 計画を書く手順（保存・下書き・消す・取り消す・状態・経路の結び付け → docs/specs/plans.md）。
 *
 * どれも Unit of Work の中で計画の集約を読む → メソッドを呼ぶ → 保存する。版と状態の変化は、集約が出すイベントを受けた投影
 * （`PlanHistoryProjection`）が同じトランザクションで書き足す（ここでは書かない）。
 *
 * **1 つの経路は 1 つの計画にだけ結び付く**。経路を結び付けるとき、ほかの計画に付いていれば、ここで元の計画を読んで外してから
 * 結び付ける（[takeOver]）。`plan_tracks` の主キーが経路の id なので、結び付ける計画を保存する時点で元の計画から外れている必要があり、
 * 保存の後に走るポリシーでは間に合わない。
 */
@Singleton
class PlanEditUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val plans: PlanRepository,
  private val drafts: PlanDraftRepository,
  private val queries: PlanLinkQueries,
  private val history: PlanHistoryWriter,
  private val clock: Clock,
) {

  private val logger = Logger("PlanEditUseCase")

  /**
   * 計画を保存する（新しければ作る）。[draftId] の下書きは同じトランザクションで消す。[linkTrackIds] の経路を手で結び付け
   * （ほかの計画に付いていれば付け替える。下書きの後で消された経路は落とす）、[unlinkTrackIds] の結び付きを外す。
   * 中身・結び付き・状態・版を全部入れるか、どれも入れないか（途中の姿が画面に流れない → adr/0066）。
   *
   * @return 保存した計画の id。
   */
  suspend fun savePlan(detail: PlanDetail, draftId: Uuid?, unlinkTrackIds: Set<Uuid> = emptySet(), linkTrackIds: Set<Uuid> = emptySet()): Uuid = unitOfWork.run {
    val now = clock.instant()
    val content = detail.toContent()
    val plan = if (detail.plan.isSaved) {
      // 消した計画を保存しても作り直さない（別の id の計画ができ、削除の取り消しで 2 つになる）。
      checkNotNull(load(plans, PlanId(detail.plan.id))) { "Plan ${detail.plan.id} no longer exists" }
    } else {
      // 新しい計画は空で作り、下の revise で中身を入れる（作ったときに id が振られる → adr/0077）。
      Plan.create(content.copy(items = emptyList()), now)
    }
    val planId = plan.id
    // もうこの計画に結び付いているものは、結び付き方を変えないよう触らない（下書きの後に記録の開始で同じ計画に結び付いたときなど）。
    val toLink = queries.loadExistingTracks(linkTrackIds.map(::TrackId)) - plan.linkedTrackIds
    for (trackId in toLink) takeOver(trackId, planId, now)
    plan.revise(content, toLink, unlinkTrackIds.map(::TrackId), now)
    save(plans, plan)
    draftId?.let { load(drafts, PlanDraftId(it)) }?.let { delete(drafts, it) }
    logger.i("Saved plan ${planId.value} (linked ${toLink.size}, unlinked ${unlinkTrackIds.size})")
    planId.value
  }

  /**
   * 下書きに残す（[draftId] があれば上書き。保存済みの計画なら、その計画の下書きを上書きする）。下書きの id を返す。
   * [unlinkTrackIds]・[linkTrackIds] は外す・結び付ける予定の経路（保存したときに入るので、下書きにも持つ）。
   */
  suspend fun saveDraft(draftId: Uuid?, detail: PlanDetail, unlinkTrackIds: Set<Uuid> = emptySet(), linkTrackIds: Set<Uuid> = emptySet()): Uuid = unitOfWork.run {
    val now = clock.instant()
    val planId = detail.plan.id.takeIf { detail.plan.isSaved }?.let(::PlanId)
    // 計画ごとに下書きは 1 つ。渡された id の下書きがまだ無ければ、その id で作る（画面が書く前に id を控えておけるように）。
    val id = draftId?.let(::PlanDraftId) ?: planId?.let { queries.loadDraftOfPlan(it) }
    val unlink = unlinkTrackIds.mapTo(LinkedHashSet(), ::TrackId)
    val link = linkTrackIds.mapTo(LinkedHashSet(), ::TrackId)
    val draft = id?.let { load(drafts, it) }
    val saved = if (draft != null) {
      draft.rewrite(detail.toContent(), unlink, link, now)
      save(drafts, draft)
    } else {
      save(drafts, PlanDraft.create(planId, detail.toContent(), unlink, link, now, id ?: PlanDraftId.new()))
    }
    logger.i("Saved plan draft ${saved.value}")
    saved.value
  }

  suspend fun deleteDraft(draftId: Uuid) {
    unitOfWork.run { load(drafts, PlanDraftId(draftId))?.let { delete(drafts, it) } }
  }

  /**
   * 計画を消す（行・結び付き・下書き・版・状態の変化も）。取り消しの控えを取り、その番号を返す（計画が無ければ null）。
   * 下書きは別の集約なので、ここで一緒に消す（`plan_drafts.planId` の外部キーは、コミットのときに確かめるだけ）。
   * 版と状態の変化は計画の CASCADE で消えるので、消す前に控え、取り消しで入れ直す。
   */
  suspend fun deletePlan(planId: Uuid): UndoToken? {
    val id = PlanId(planId)
    val undoable = unitOfWork.runUndoable {
      val plan = load(plans, id) ?: return@runUndoable false
      queries.loadDraftOfPlan(id)?.let { load(drafts, it) }?.let { delete(drafts, it) }
      val kept = history.snapshot(id)
      plan.delete()
      delete(plans, plan)
      onUndo { history.restore(kept) }
      true
    }
    if (!undoable.result) return null
    logger.i("Deleted plan $planId")
    return undoable.undoToken
  }

  /** 計画の削除を取り消す（もっと新しい控えがある・戻せなかったときは false）。ポリシーは走らせない。 */
  suspend fun undoDeletePlan(token: UndoToken): Boolean = unitOfWork.undo(token)

  /** 手で完了・中止にする（保存を待たず、すぐ入る）。 */
  suspend fun setStatus(planId: Uuid, status: PlanStatus) = edit(planId) { it.finish(status, clock.instant()) }

  /** 手で付けた完了・中止を取り消す（自動の状態に戻す）。 */
  suspend fun undoStatus(planId: Uuid) = edit(planId) { it.undoFinish(clock.instant()) }

  /** 「完了にしますか？」に答える: [complete] なら完了にする（手で付ける完了と同じ）。[stopAsking] なら、この計画ではもう聞かない。 */
  suspend fun answerCompletion(planId: Uuid, complete: Boolean, stopAsking: Boolean) = edit(planId) {
    if (stopAsking) it.turnOffCompletionPrompt()
    if (complete) it.finish(PlanStatus.DONE, clock.instant())
  }

  /**
   * 経路を結び付ける（すぐ入る。記録の開始で使う → docs/specs/plans.md の「記録の開始で聞く」）。ほかの計画に結び付いていれば付け替え、
   * 元の計画の状態も求め直す。計画の詳細での結び付けは [savePlan] で入る。
   */
  suspend fun linkTrack(planId: Uuid, trackId: Uuid, source: PlanTrackSource) {
    unitOfWork.run {
      val plan = load(plans, PlanId(planId)) ?: return@run
      val now = clock.instant()
      takeOver(TrackId(trackId), PlanId(planId), now)
      plan.linkTrack(TrackId(trackId), source, now)
      save(plans, plan)
    }
    logger.i("Linked track $trackId to plan $planId (${source.name})")
  }

  /** [trackId] の経路がほかの計画に結び付いていれば、その計画から外す（[planId] の計画へ移す前に）。 */
  private suspend fun UnitOfWorkScope.takeOver(trackId: TrackId, planId: PlanId, now: Instant) {
    val owner = queries.loadPlanOfTrack(trackId)?.takeIf { it != planId } ?: return
    val previous = load(plans, owner) ?: return
    previous.unlinkTrack(trackId, PlanStatusReason.UNLINKED, now)
    save(plans, previous)
  }

  private suspend fun edit(planId: Uuid, change: (Plan) -> Unit) {
    unitOfWork.run {
      val plan = load(plans, PlanId(planId)) ?: return@run
      change(plan)
      save(plans, plan)
    }
  }
}

/** 画面の写し（[PlanDetail]）を集約の中身にする。画面で足した行は、足したときに振った id のまま入れる（→ adr/0077）。 */
internal fun PlanDetail.toContent(): PlanContent {
  val ordered = normalized()
  return PlanContent(
    title = ordered.plan.title,
    note = ordered.plan.note,
    startDate = ordered.plan.startDate,
    dayCount = ordered.plan.dayCount,
    items = ordered.items.map {
      PlanItem(
        id = it.id,
        dayIndex = it.dayIndex,
        position = it.position,
        placeId = it.place?.placeId?.let(::PlaceId),
        title = it.title,
        note = it.note,
        plannedTime = it.plannedTime,
        stayMinutes = it.stayMinutes,
      )
    },
  )
}
