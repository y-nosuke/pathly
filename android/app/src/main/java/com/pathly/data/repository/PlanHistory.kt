package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.data.local.entity.PlanVersionEntity
import com.pathly.domain.plan.PlanHistoryWriter
import com.pathly.domain.plan.PlanStatusTransition
import com.pathly.domain.plan.PlanVersionReason
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.shared.PlanId
import com.pathly.util.Logger
import java.time.Instant
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 計画の変更の履歴（版・状態の変化）を書き足すもの（→ docs/specs/plans.md の「変更の履歴」・adr/0054）。
 *
 * 投影（`PlanHistoryProjection`）が Unit of Work の中で呼ぶ（場所をまとめた・消したときの理由付きの版も、計画の集約が出す `PlanSaved` から）。
 */
@Singleton
class PlanHistory @Inject constructor(
  private val planDao: PlanDao,
) : PlanHistoryWriter {
  private val logger = Logger("PlanHistory")

  override suspend fun addVersion(planId: PlanId, at: Instant, reason: PlanVersionReason?): Uuid? {
    val plan = planDao.getPlan(planId.value) ?: return null
    // 版には場所のその時の名前と座標も写す（→ adr/0054）。行の数によらず、結合の問い合わせ 1 回で読む。
    val detail = PlanDetail(plan.toPlan(), planDao.getItemsWithPlace(planId.value).map { it.toPlanItem() })
    return planDao.addVersion(planId.value, Date.from(at), reason?.name, PlanVersionCodec.ifChanged(PlanVersionCodec.encode(detail)))
  }

  override suspend fun addStatusChange(planId: PlanId, transition: PlanStatusTransition, versionId: Uuid?): Uuid {
    logger.i("Plan ${planId.value} status -> ${transition.status.name} (${transition.reason.name})")
    val change = PlanStatusChangeEntity(
      planId = planId.value,
      changedAt = Date.from(transition.at),
      status = transition.status.name,
      reason = transition.reason.name,
      versionId = versionId,
    )
    planDao.insertStatusChange(change)
    return change.id
  }

  /** 足した版を消す（取り消し）。 */
  override suspend fun deleteVersions(versionIds: Collection<Uuid>) {
    if (versionIds.isNotEmpty()) planDao.deleteVersions(versionIds.toList())
  }

  override suspend fun deleteStatusChanges(changeIds: Collection<Uuid>) {
    if (changeIds.isNotEmpty()) planDao.deleteStatusChanges(changeIds.toList())
  }

  override suspend fun snapshot(planId: PlanId): PlanHistoryWriter.Snapshot = Kept(planDao.getVersions(planId.value), planDao.getStatusChanges(planId.value))

  override suspend fun restore(snapshot: PlanHistoryWriter.Snapshot) {
    val kept = snapshot as Kept
    // 状態の変化が版を指すので、版を先に入れる。
    if (kept.versions.isNotEmpty()) planDao.insertVersions(kept.versions)
    if (kept.statusChanges.isNotEmpty()) planDao.insertStatusChanges(kept.statusChanges)
  }

  private class Kept(val versions: List<PlanVersionEntity>, val statusChanges: List<PlanStatusChangeEntity>) : PlanHistoryWriter.Snapshot
}
