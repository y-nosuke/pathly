package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.data.local.entity.PlanVersionEntity
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.plan.PlanHistoryWriter
import com.pathly.domain.plan.PlanStatusTransition
import com.pathly.domain.shared.PlanId
import com.pathly.util.Logger
import java.time.Instant
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 計画の変更の履歴（版・状態の変化）を書き足すもの（→ docs/specs/plans.md の「変更の履歴」・adr/0054）。
 *
 * 計画の保存・状態の変化では、投影（`PlanHistoryProjection`）が Unit of Work の中で呼ぶ。
 * 場所を手で消した・まとめたときの理由付きの版（[recordAutoVersions]・[deleteVersions]）は、場所の側の今の道が呼ぶ（#367 で移す）。
 */
@Singleton
class PlanHistory @Inject constructor(
  private val planDao: PlanDao,
) : PlanHistoryWriter {
  private val logger = Logger("PlanHistory")

  /** 今の時刻（場所の側の今の道の版に付ける。テストで差し替える）。 */
  internal var now: () -> Instant = { Instant.now() }

  override suspend fun addVersion(planId: PlanId, at: Instant, reason: PlanVersionReason?): Long? {
    val plan = planDao.getPlan(planId.value) ?: return null
    // 版には場所のその時の名前と座標も写す（→ adr/0054）。行の数によらず、結合の問い合わせ 1 回で読む。
    val detail = PlanDetail(plan.toPlan(), planDao.getItemsWithPlace(planId.value).map { it.toPlanItem() })
    return planDao.addVersion(planId.value, Date.from(at), reason?.name, PlanVersionCodec.ifChanged(PlanVersionCodec.encode(detail)))
  }

  override suspend fun addStatusChange(planId: PlanId, transition: PlanStatusTransition, versionId: Long?): Long {
    logger.i("Plan ${planId.value} status -> ${transition.status.name} (${transition.reason.name})")
    return planDao.insertStatusChange(
      PlanStatusChangeEntity(
        planId = planId.value,
        changedAt = Date.from(transition.at),
        status = transition.status.name,
        reason = transition.reason.name,
        versionId = versionId,
      ),
    )
  }

  /** 足した版を消す（取り消し。場所の削除・まとめの取り消しも、その操作でできた版をこれで消す）。 */
  override suspend fun deleteVersions(versionIds: Collection<Long>) {
    if (versionIds.isNotEmpty()) planDao.deleteVersions(versionIds.toList())
  }

  override suspend fun deleteStatusChanges(changeIds: Collection<Long>) {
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

  /**
   * 場所を手で消した・まとめたことで中身が変わった計画に、理由付きの版を残す（→ docs/specs/plans.md の「計画で使っている場所」）。
   * 足した版の id を返す（取り消したときに消すため）。場所の側の今の道のためのもの（#367 で計画の集約とポリシーに移す）。
   */
  suspend fun recordAutoVersions(planIds: Collection<Long>, reason: PlanVersionReason): List<Long> = planIds.distinct().mapNotNull { planId ->
    addVersion(PlanId(planId), now(), reason)
  }.also { if (it.isNotEmpty()) logger.i("Recorded ${it.size} plan versions (${reason.name})") }
}
