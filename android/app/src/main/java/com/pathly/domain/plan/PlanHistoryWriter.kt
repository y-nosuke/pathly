package com.pathly.domain.plan

import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.shared.PlanId
import java.time.Instant

/**
 * 計画の版（`plan_versions`）と状態の変化（`plan_status_changes`）を書き足すもの（→ adr/0054）。集約の外の記録で、
 * 書くのは投影（`PlanHistoryProjection`）と、取り消しで版を戻す `PlanEditUseCase`。実装は data。
 */
interface PlanHistoryWriter {

  /**
   * [planId] の計画の今の中身（DB の姿）を版にする。場所はその時の名前と座標も写す。
   * 中身が最新の版と同じなら作らず null。作った版の id を返す。
   */
  suspend fun addVersion(planId: PlanId, at: Instant, reason: PlanVersionReason?): Long?

  /** 状態の変化を 1 行足し、その id を返す。[versionId] は同じ保存でできた版。 */
  suspend fun addStatusChange(planId: PlanId, transition: PlanStatusTransition, versionId: Long?): Long

  /** 足した版を消す（取り消し）。 */
  suspend fun deleteVersions(versionIds: Collection<Long>)

  /** 足した状態の変化を消す（取り消し）。 */
  suspend fun deleteStatusChanges(changeIds: Collection<Long>)

  /** [planId] の版と状態の変化の控え（計画を消す前に取り、取り消しで [restore] する。計画を消すと CASCADE で消えるため）。 */
  suspend fun snapshot(planId: PlanId): Snapshot

  /** 控えの版と状態の変化を、元の id のまま入れ直す（計画を入れ直した後に呼ぶ）。 */
  suspend fun restore(snapshot: Snapshot)

  /** 版と状態の変化の控え（中身は実装だけが知る）。 */
  interface Snapshot
}
