package com.pathly.domain.usecase

import com.pathly.domain.model.PlanActuals
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.model.PlanCompletion
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.repository.PlanRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import javax.inject.Inject

/**
 * 「完了にしますか？」を聞くか確かめ、答えを書く（→ docs/specs/plans.md の「完了にするか聞く」）。
 * 記録を止めたとき（記録画面）と、計画の詳細で保存したときの両方から使う。
 */
class PlanCompletionUseCase @Inject constructor(
  private val planRepository: PlanRepository,
) {

  /**
   * [planId] の計画（保存済みの今の中身・状態・結び付き）が聞く条件に当たれば、見せる中身。当たらなければ null。
   * 結び付いた経路をまだ記録していれば聞かない（最後の記録ではない）。
   */
  suspend fun check(planId: Long, today: LocalDate): PlanCompletePrompt? {
    val detail = planRepository.loadPlan(planId) ?: return null
    val linked = planRepository.observePlanTracks(planId).first().mapTo(HashSet()) { it.trackId }
    if (PlanActuals.recordingTrackId(linked, planRepository.observeTrackStarts().first()) != null) return null
    val visited = PlanActuals.visitedPlaceIds(linked, planRepository.observeTrackVisits().first())
    val places = detail.items.mapNotNull { it.place }
    if (!PlanCompletion.shouldAsk(detail.plan, places.map { it.placeId }, visited, today)) return null
    return PlanCompletePrompt(
      planId = planId,
      title = detail.plan.title,
      placeCount = places.size,
      visitedCount = PlanActuals.visitedItemCount(places.map { it.placeId }, visited),
      unvisitedNames = places.filter { it.placeId !in visited }.distinctBy { it.placeId }.map { it.name },
    )
  }

  /** 答えを書く: [complete] なら完了にする（手で付ける完了と同じ）。[stopAsking] なら、この計画ではもう聞かない。 */
  suspend fun answer(planId: Long, complete: Boolean, stopAsking: Boolean) {
    if (stopAsking) planRepository.turnOffCompletionPrompt(planId)
    if (complete) planRepository.setPlanStatus(planId, PlanStatus.DONE)
  }
}
