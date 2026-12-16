package com.pathly.domain.policy

import com.pathly.domain.place.PlaceDeleted
import com.pathly.domain.place.PlaceMerged
import com.pathly.domain.plan.PlanRepository
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所をまとめた（[PlaceMerged]）・消した（[PlaceDeleted]）ら、その場所の計画の行を付け替える・消す
 * （→ adr/0050・docs/specs/plans.md の「計画で使っている場所」・docs/designs/domain-model.md の「ポリシー」）。
 *
 * 計画は理由付きの `PlanSaved` を出し、投影が理由付きの版を書き足す。場所の行を消すのはポリシーの後なので、ここではまだ行を引ける。
 * `plan_items.placeId` の外部キーは確認を遅らせた NO ACTION なので、ここで直し忘れるとコミットのときに違反になって全部戻る
 * （場所の Repository も、計画の行が残る場所を消すと例外にする）。
 */
@Singleton
class PlanItemsOfPlacePolicy @Inject constructor(
  private val plans: PlanRepository,
  private val queries: PlanLinkQueries,
  private val clock: Clock,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PlaceMerged || event is PlaceDeleted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val placeId = when (event) {
      is PlaceMerged -> event.placeId
      is PlaceDeleted -> event.placeId
      else -> return
    }
    val planIds = queries.loadPlansUsingPlace(placeId)
    if (planIds.isEmpty()) return
    val now = clock.instant()
    var changed = 0
    for (plan in scope.loadAll(plans, planIds)) {
      val edited = when (event) {
        is PlaceMerged -> plan.repointPlace(placeId, event.into, now)
        else -> plan.removePlace(placeId, now)
      }
      if (!edited) continue
      scope.save(plans, plan)
      changed++
    }
    logger.i("Updated $changed plans for ${event::class.simpleName} of place ${placeId.value}")
  }

  private companion object {
    val logger = Logger("PlanItemsOfPlacePolicy")
  }
}
