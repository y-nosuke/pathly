package com.pathly.domain.policy

import com.pathly.domain.plan.PlanHistoryWriter
import com.pathly.domain.plan.PlanSaved
import com.pathly.domain.plan.PlanStatusChanged
import com.pathly.domain.plan.PlanStatusTransition
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.UnitOfWorkScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 計画の版（`plan_versions`）と状態の変化（`plan_status_changes`）を書き足す投影（→ adr/0054・docs/designs/domain-model.md の「ポリシー」）。
 *
 * - [PlanSaved]: 中身が前の版と違えば版を書く。その保存で状態も変わったら、状態の変化をその版にひも付けて書く
 *   （1 つのイベントで受けるので、ほかのイベントとの順番に頼らない）。
 * - [PlanStatusChanged]: 保存の外の状態の変化を書く（版にはひも付けない）。
 *
 * 書いた行は取り消しで消す（[UnitOfWorkScope.onUndo]。取り消しのできる操作で計画を直したときだけ効く）。
 */
@Singleton
class PlanHistoryProjection @Inject constructor(
  private val history: PlanHistoryWriter,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is PlanSaved || event is PlanStatusChanged

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    when (event) {
      is PlanSaved -> {
        val versionId = history.addVersion(event.planId, event.at, event.reason)
        versionId?.let { id -> scope.onUndo { history.deleteVersions(listOf(id)) } }
        event.statusChange?.let { addStatusChange(event.planId, it, versionId, scope) }
      }

      is PlanStatusChanged -> addStatusChange(event.planId, event.transition, versionId = null, scope)
    }
  }

  private suspend fun addStatusChange(planId: PlanId, transition: PlanStatusTransition, versionId: Uuid?, scope: UnitOfWorkScope) {
    val id = history.addStatusChange(planId, transition, versionId)
    scope.onUndo { history.deleteStatusChanges(listOf(id)) }
  }
}
