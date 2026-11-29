package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanStatusRules
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.model.TrackStart
import com.pathly.util.Logger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 計画の状態の求め直しと、変更の履歴の記録（→ docs/specs/plans.md の「計画の状態」「変更の履歴」・adr/0054）。
 *
 * 状態の材料（結び付いた経路・記録中か・日付と日数・今日）が変わる所から [recompute] を呼ぶ。経路の削除（`plan_tracks` は CASCADE）や
 * 記録の停止は計画の側のコードを通らないので、経路の側（`GpsTrackRepositoryImpl`・記録のサービス）からも呼ぶ。
 * 最後の日が過ぎただけでは何も起きないので、アプリを開いたとき・計画を読むときに [refreshAll]・[recompute]（[PlanStatusReason.DAY_PASSED]）で確かめる。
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
  internal var zone: () -> ZoneId = { ZoneId.systemDefault() }

  private fun today(): LocalDate = now().atZone(zone()).toLocalDate()

  /**
   * [planId] の計画の自動の状態を求め直し、変わっていれば計画に書いて状態の変化を残す。手で付けた完了・中止は変えない。
   * [versionId] は同じ保存でできた版（状態の変化をひも付ける）。変わった後の状態を返す（変わらなければ null）。
   */
  suspend fun recompute(planId: Long, reason: PlanStatusReason, versionId: Long? = null): PlanStatus? = mutex.withLock {
    val plan = planDao.getPlan(planId) ?: return@withLock null
    recomputeLocked(plan, reason, versionId)
  }

  /** [trackId] の経路が結び付いた計画を求め直す（結び付いていなければ何もしない）。 */
  suspend fun recomputeForTrack(trackId: Long, reason: PlanStatusReason) {
    val planId = planDao.planIdOfTrack(trackId) ?: return
    recompute(planId, reason)
  }

  /** [trackId] の経路が結び付いている計画（無ければ null）。 */
  suspend fun planIdOfTrack(trackId: Long): Long? = planDao.planIdOfTrack(trackId)

  /** すべての計画を求め直す（アプリを開いたとき。最後の日が過ぎたことに気付くため）。 */
  suspend fun refreshAll() = mutex.withLock {
    planDao.getAllPlans().forEach { recomputeLocked(it, PlanStatusReason.DAY_PASSED, versionId = null) }
  }

  private suspend fun recomputeLocked(entity: PlanEntity, reason: PlanStatusReason, versionId: Long?): PlanStatus? {
    if (entity.statusSetManually) return null
    val current = PlanStatus.of(entity.status)
    val linked = linkedStarts(entity.id)
    val plan = entity.toPlan()
    val next = PlanStatusRules.autoStatus(plan, linked, today(), zone())
    if (next == current) return null
    val at = Date.from(now())
    // 時刻は実際に変わった時刻（最後の日が過ぎた完了は最後の日の翌日 0:00）。気付くのが遅れても履歴の時刻はずれない。
    val changedAt = if (reason == PlanStatusReason.DAY_PASSED && next == PlanStatus.DONE) {
      PlanStatusRules.lastDay(plan, linked, zone())?.let { PlanStatusRules.dayPassedAt(it, zone()) }
        ?.let { minOf(maxOf(it, entity.statusChangedAt), at) } ?: at
    } else {
      at
    }
    write(entity.id, next, manual = false, changedAt = changedAt, reason = reason, versionId = versionId)
    logger.i("Plan ${entity.id} status ${current.name} -> ${next.name} (${reason.name})")
    return next
  }

  /** 手で完了・中止にする（準備中・旅行中のときだけ）。 */
  suspend fun setManually(planId: Long, status: PlanStatus) = mutex.withLock {
    require(status == PlanStatus.DONE || status == PlanStatus.CANCELLED)
    val entity = planDao.getPlan(planId) ?: return@withLock
    if (!PlanStatusRules.canFinishManually(entity.toPlan())) return@withLock
    write(planId, status, manual = true, changedAt = Date.from(now()), reason = PlanStatusReason.MANUAL, versionId = null)
    logger.i("Plan $planId set ${status.name} manually")
  }

  /** 手で付けた完了・中止を取り消し、自動の状態を求め直す。 */
  suspend fun undoManual(planId: Long) = mutex.withLock {
    val entity = planDao.getPlan(planId) ?: return@withLock
    if (!PlanStatusRules.canUndoManually(entity.toPlan())) return@withLock
    val next = PlanStatusRules.autoStatus(entity.toPlan(), linkedStarts(planId), today(), zone())
    write(planId, next, manual = false, changedAt = Date.from(now()), reason = PlanStatusReason.UNDO, versionId = null)
    logger.i("Plan $planId manual status undone -> ${next.name}")
  }

  private suspend fun write(planId: Long, status: PlanStatus, manual: Boolean, changedAt: Date, reason: PlanStatusReason, versionId: Long?) {
    planDao.updateStatus(planId, status.name, manual, changedAt)
    planDao.insertStatusChange(PlanStatusChangeEntity(planId = planId, changedAt = changedAt, status = status.name, reason = reason.name, versionId = versionId))
  }

  private suspend fun linkedStarts(planId: Long): List<TrackStart> {
    val ids = planDao.getPlanTracks(planId).map { it.trackId }
    if (ids.isEmpty()) return emptyList()
    return planDao.getTrackStarts(ids).map { TrackStart(it.id, it.startTime, it.isActive) }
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
