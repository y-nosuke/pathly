package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanStatusRules
import com.pathly.domain.model.PlanVersionReason
import com.pathly.util.Logger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 計画の状態の求め直しと、変更の履歴の記録（→ docs/specs/plans.md の「計画の状態」「変更の履歴」・adr/0054）。
 *
 * 自動の状態は結び付いた経路があるかだけで決まる（→ adr/0060）。結び付きが変わる所から [recompute] を呼ぶ。経路の削除
 * （`plan_tracks` は CASCADE）は計画の側のコードを通らないので、経路の側（`GpsTrackRepositoryImpl`）からも呼ぶ。
 * 完了は自動では付けず、日付や時間の経過では状態は変わらない。
 */
@Singleton
class PlanHistory @Inject constructor(
  private val planDao: PlanDao,
) {
  private val logger = Logger("PlanHistory")

  // 同じ計画を続けて求め直したときに、状態の変化を 2 回書かないように順に行う。
  private val mutex = Mutex()

  /** 今の時刻（テストで差し替える）。 */
  internal var now: () -> Instant = { Instant.now() }

  /**
   * [planId] の計画の自動の状態を求め直し、変わっていれば計画に書いて状態の変化を残す。完了・中止は変えない。
   * [versionId] は同じ保存でできた版（状態の変化をひも付ける）。変わった後の状態を返す（変わらなければ null）。
   */
  suspend fun recompute(planId: Long, reason: PlanStatusReason, versionId: Long? = null): PlanStatus? = mutex.withLock {
    val plan = planDao.getPlan(planId) ?: return@withLock null
    recomputeLocked(plan, reason, versionId)
  }

  /** [trackId] の経路が結び付いている計画（無ければ null）。 */
  suspend fun planIdOfTrack(trackId: Long): Long? = planDao.planIdOfTrack(trackId)

  private suspend fun recomputeLocked(entity: PlanEntity, reason: PlanStatusReason, versionId: Long?): PlanStatus? {
    val current = PlanStatus.of(entity.status)
    // 完了・中止はどれも手で付けたもので、自動では変えない（→ adr/0060）。
    if (current == PlanStatus.DONE || current == PlanStatus.CANCELLED) return null
    val next = PlanStatusRules.autoStatus(planDao.getPlanTracks(entity.id).isNotEmpty())
    if (next == current) return null
    write(entity.id, next, changedAt = Date.from(now()), reason = reason, versionId = versionId)
    logger.i("Plan ${entity.id} status ${current.name} -> ${next.name} (${reason.name})")
    return next
  }

  /** 手で完了・中止にする（準備中・旅行中のときだけ）。 */
  suspend fun setManually(planId: Long, status: PlanStatus) = mutex.withLock {
    require(status == PlanStatus.DONE || status == PlanStatus.CANCELLED)
    val entity = planDao.getPlan(planId) ?: return@withLock
    if (!PlanStatusRules.canFinishManually(entity.toPlan())) return@withLock
    write(planId, status, changedAt = Date.from(now()), reason = PlanStatusReason.MANUAL, versionId = null)
    logger.i("Plan $planId set ${status.name} manually")
  }

  /** 完了・中止を取り消し、自動の状態を求め直す。 */
  suspend fun undoManual(planId: Long) = mutex.withLock {
    val entity = planDao.getPlan(planId) ?: return@withLock
    if (!PlanStatusRules.canUndoManually(entity.toPlan())) return@withLock
    val next = PlanStatusRules.autoStatus(planDao.getPlanTracks(planId).isNotEmpty())
    write(planId, next, changedAt = Date.from(now()), reason = PlanStatusReason.UNDO, versionId = null)
    logger.i("Plan $planId manual status undone -> ${next.name}")
  }

  private suspend fun write(planId: Long, status: PlanStatus, changedAt: Date, reason: PlanStatusReason, versionId: Long?) {
    planDao.updateStatus(planId, status.name, changedAt)
    planDao.insertStatusChange(PlanStatusChangeEntity(planId = planId, changedAt = changedAt, status = status.name, reason = reason.name, versionId = versionId))
  }

  /**
   * 場所を手で消した・まとめたことで中身が変わった計画に、理由付きの版を残す（→ docs/specs/plans.md の「計画で使っている場所」）。
   * 足した版の id を返す（取り消したときに消すため）。
   */
  suspend fun recordAutoVersions(planIds: Collection<Long>, reason: PlanVersionReason): List<Long> = planIds.distinct().mapNotNull { planId ->
    val plan = planDao.getPlan(planId) ?: return@mapNotNull null
    val detail = PlanDetail(plan.toPlan(), planDao.getItemsWithPlace(planId).map { it.toPlanItem() })
    planDao.addVersion(planId, Date.from(now()), reason.name, PlanVersionCodec.ifChanged(PlanVersionCodec.encode(detail)))
  }.also { if (it.isNotEmpty()) logger.i("Recorded ${it.size} plan versions (${reason.name})") }

  /** 場所の削除・まとめを取り消したときに、その操作でできた版を消す（取り消し＝無かったことにする）。 */
  suspend fun deleteVersions(versionIds: List<Long>) {
    if (versionIds.isNotEmpty()) planDao.deleteVersions(versionIds)
  }
}
