package com.pathly.domain.usecase

import com.pathly.domain.model.PlanActuals
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.model.PlanCompletion
import com.pathly.domain.model.PlanCompletionCheck
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.repository.PlanRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import javax.inject.Inject

/**
 * 「完了にしますか？」を聞くか確かめ、答えを書く（→ docs/specs/plans.md の「完了にするか聞く」・adr/0060）。
 *
 * - 記録を止めたとき（記録画面）: 完了の条件に当たっていれば、止めるたびに聞く（[checkOnStop]）。
 * - 計画の詳細で保存したとき: 保存の前（[before]）と後で条件を一つずつ比べ、新しく当たったものがあれば聞く（[checkOnSave]）。
 *
 * どちらも、完了の候補（旅行中で、記録中でない）で、「もう聞かない」にしていない計画だけ。
 */
class PlanCompletionUseCase @Inject constructor(
  private val planRepository: PlanRepository,
) {

  /** 記録を止めたとき: 条件に当たっていれば見せる中身。当たらなければ null。 */
  suspend fun checkOnStop(planId: Long, today: LocalDate): PlanCompletePrompt? {
    val current = load(planId, today) ?: return null
    if (current.detail.plan.completionPromptOff || current.check?.met != true) return null
    return current.prompt()
  }

  /** 保存の前の条件（保存済みの今の中身・結び付きから）。完了の候補でない・一度も保存していない計画は null。 */
  suspend fun before(planId: Long, today: LocalDate): PlanCompletionCheck? = if (planId == 0L) null else load(planId, today)?.check

  /** 保存の後: [before] では当たっていなかった条件に新しく当たっていれば見せる中身。当たらなければ null。 */
  suspend fun checkOnSave(planId: Long, before: PlanCompletionCheck?, today: LocalDate): PlanCompletePrompt? {
    val current = load(planId, today) ?: return null
    val check = current.check ?: return null
    if (current.detail.plan.completionPromptOff || !check.newlyMetSince(before)) return null
    return current.prompt()
  }

  /** 答えを書く: [complete] なら完了にする（手で付ける完了と同じ）。[stopAsking] なら、この計画ではもう聞かない。 */
  suspend fun answer(planId: Long, complete: Boolean, stopAsking: Boolean) {
    if (stopAsking) planRepository.turnOffCompletionPrompt(planId)
    if (complete) planRepository.setPlanStatus(planId, PlanStatus.DONE)
  }

  private class Loaded(val detail: PlanDetail, val visited: Set<Long>, val check: PlanCompletionCheck?) {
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

  private suspend fun load(planId: Long, today: LocalDate): Loaded? {
    val detail = planRepository.loadPlan(planId) ?: return null
    val linked = planRepository.observePlanTracks(planId).first().mapTo(HashSet()) { it.trackId }
    val starts = planRepository.observeTrackStarts().first()
    val visits = planRepository.observeTrackVisits().first()
    return Loaded(detail, PlanActuals.visitedPlaceIds(linked, visits), PlanCompletion.check(detail, linked, starts, visits, today))
  }
}
