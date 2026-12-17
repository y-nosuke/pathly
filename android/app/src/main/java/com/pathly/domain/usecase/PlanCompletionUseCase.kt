package com.pathly.domain.usecase

import com.pathly.domain.query.PlanActuals
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.query.PlanCompletion
import com.pathly.domain.query.PlanCompletionCheck
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanQueries
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import javax.inject.Inject
import kotlin.uuid.Uuid

/**
 * 「完了にしますか？」を聞くか確かめ、答えを書く（→ docs/specs/plans.md の「完了にするか聞く」・adr/0060）。
 *
 * - 記録を止めたとき（記録画面）: 完了の条件に当たっていれば、止めるたびに聞く（[checkOnStop]）。
 * - 計画の詳細で保存したとき: 保存の前（[before]）と後で条件を一つずつ比べ、新しく当たったものがあれば聞く（[checkOnSave]）。
 *
 * どちらも、完了の候補（旅行中で、記録中でない）で、「もう聞かない」にしていない計画だけ。
 */
class PlanCompletionUseCase @Inject constructor(
  private val planQueries: PlanQueries,
  private val planEdit: PlanEditUseCase,
) {

  /** 記録を止めたとき: 条件に当たっていれば見せる中身。当たらなければ null。 */
  suspend fun checkOnStop(planId: Uuid, today: LocalDate): PlanCompletePrompt? {
    val current = load(planId, today) ?: return null
    if (current.detail.plan.completionPromptOff || current.check?.met != true) return null
    return current.prompt()
  }

  /** 保存の前の条件（保存済みの今の中身・結び付きから）。完了の候補でない・一度も保存していない計画は null。 */
  suspend fun before(planId: Uuid, today: LocalDate): PlanCompletionCheck? = if (planId == Uuid.NIL) null else load(planId, today)?.check

  /** 保存の後: [before] では当たっていなかった条件に新しく当たっていれば見せる中身。当たらなければ null。 */
  suspend fun checkOnSave(planId: Uuid, before: PlanCompletionCheck?, today: LocalDate): PlanCompletePrompt? {
    val current = load(planId, today) ?: return null
    val check = current.check ?: return null
    if (current.detail.plan.completionPromptOff || !check.newlyMetSince(before)) return null
    return current.prompt()
  }

  /** 答えを書く: [complete] なら完了にする（手で付ける完了と同じ）。[stopAsking] なら、この計画ではもう聞かない。 */
  suspend fun answer(planId: Uuid, complete: Boolean, stopAsking: Boolean) {
    planEdit.answerCompletion(planId, complete, stopAsking)
  }

  private class Loaded(val detail: PlanDetail, val visited: Set<Uuid>, val check: PlanCompletionCheck?) {
    fun prompt(): PlanCompletePrompt {
      val places = detail.items.mapNotNull { it.place }
      return PlanCompletePrompt(
        planId = detail.plan.id,
        title = detail.plan.title,
        placeCount = places.size,
        visitedCount = PlanActuals.visitedItemCount(places.map { it.placeId }, visited),
        unvisitedNames = places.filter { it.placeId !in visited }.distinctBy { it.placeId }.map { it.name },
      )
    }
  }

  private suspend fun load(planId: Uuid, today: LocalDate): Loaded? {
    val detail = planQueries.loadPlan(planId) ?: return null
    val linked = planQueries.observePlanTracks(planId).first().mapTo(HashSet()) { it.trackId }
    val starts = planQueries.observeTrackStarts().first()
    val visits = planQueries.observeTrackVisits().first()
    return Loaded(detail, PlanActuals.visitedPlaceIds(linked, visits), PlanCompletion.check(detail, linked, starts, visits, today))
  }
}
