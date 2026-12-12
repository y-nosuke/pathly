package com.pathly.domain.plan

import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlanId
import java.time.Instant

// 計画の集約（[Plan]）が出すイベント（→ docs/designs/domain-model.md の「計画」）。
// 版（`plan_versions`）と状態の変化（`plan_status_changes`）は集約の外の記録で、投影（`PlanHistoryProjection`）がこれを受けて書き足す。

/** 状態の移り変わり（変わった後の状態・理由・時刻）。 */
data class PlanStatusTransition(val status: PlanStatus, val reason: PlanStatusReason, val at: Instant)

/**
 * 計画を保存した（[Plan.revise]・場所をまとめた・消したことで行が変わった）。投影は、中身が前の版と違えば版を書く。
 *
 * @property statusChange この保存で状態も変わったなら、その変化（版にひも付けて書く）。変わらなければ null。
 * @property reason 版に残す理由。手で保存したなら null、場所をまとめた・消したことで行が変わったならその理由（→ adr/0054）。
 */
data class PlanSaved(
  val planId: PlanId,
  val at: Instant,
  val statusChange: PlanStatusTransition?,
  val reason: PlanVersionReason? = null,
) : DomainEvent

/** 保存の外で状態が変わった（手で完了・中止・取り消し、記録の開始の結び付け、外した、経路が消えた）。 */
data class PlanStatusChanged(val planId: PlanId, val transition: PlanStatusTransition) : DomainEvent

/** 計画を消した。受けるポリシーはまだ無い（アウトボックスは #369）。 */
data class PlanDeleted(val planId: PlanId) : DomainEvent
