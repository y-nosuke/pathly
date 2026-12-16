package com.pathly.domain.policy

import com.pathly.domain.plan.PlanRepository
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.TrackDeleted
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 経路を消した（[TrackDeleted]）ら、結び付いていた計画から結び付きを外し、状態を求め直す（→ adr/0060・docs/designs/domain-model.md の「ポリシー」）。
 *
 * 経路の行を消すのはポリシーの後なので、ここではまだ結び付き（`plan_tracks`）が残っていて、結び付いた計画を引ける。
 * `plan_tracks.trackId` の外部キーは確認を遅らせた NO ACTION なので、ここで外し忘れるとコミットのときに違反になって全部戻る。
 *
 * 立ち寄りの変化（`StopsChanged`）は受けない。自動の状態は結び付きだけで決まり、立ち寄りが変わっても変わらないため。
 */
@Singleton
class UnlinkDeletedTrackPolicy @Inject constructor(
  private val plans: PlanRepository,
  private val queries: PlanLinkQueries,
  private val clock: Clock,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is TrackDeleted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    val trackId = (event as TrackDeleted).trackId
    val planId = queries.loadPlanOfTrack(trackId) ?: return
    val plan = scope.load(plans, planId) ?: return
    plan.unlinkTrack(trackId, PlanStatusReason.TRACK_DELETED, clock.instant())
    scope.save(plans, plan)
    logger.i("Unlinked deleted track ${trackId.value} from plan ${planId.value}")
  }

  private companion object {
    val logger = Logger("UnlinkDeletedTrackPolicy")
  }
}
