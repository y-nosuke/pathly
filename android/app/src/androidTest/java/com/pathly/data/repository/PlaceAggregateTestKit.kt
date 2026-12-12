package com.pathly.data.repository

import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.Stop
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.policy.PlanItemsOfPlacePolicy
import com.pathly.domain.policy.Policy
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.policy.RepointMergedPlaceStopsPolicy
import com.pathly.domain.policy.UnlinkDeletedTrackPolicy
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.repository.LiveStopRepository
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.domain.usecase.MergePlacesUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date

/**
 * 本物の Room で場所・経路・計画の集約の道（Unit of Work・集約の Repository・ポリシー）を組むためのテストの道具。
 * Hilt の組み立て（`di/UnitOfWorkModule`）と同じ組み合わせを手で作る。
 *
 * [session] は今の Repository（`PlaceOperations` など）と同じものを渡す（ロックを 1 つにするため）。
 */
class PlaceAggregateTestKit(
  database: PathlyDatabase,
  val session: PlaceStopSession = PlaceStopSession(),
  val clock: Clock = Clock.systemUTC(),
  liveStops: LiveStopRepository = NoLiveStop,
) {
  val places = RoomPlaceRepository(database.placeAggregateDao(), database.googlePlaceCategoryDao())
  val tracks = RoomTrackRepository(database.trackAggregateDao())
  val placeStops = RoomPlaceStopsQueries(database.placeAggregateDao())
  val reconcileWishesPolicy = ReconcileWishesPolicy(places, placeStops, clock)

  val plans = RoomPlanRepository(database.planDao())
  val planDrafts = RoomPlanDraftRepository(database.planDao())
  val planQueries = RoomPlanQueries(database.planDao(), liveStops)
  val planLinks = RoomPlanLinkQueries(database.planDao())
  val planHistory = PlanHistory(database.planDao())

  val unitOfWork = UnitOfWork(
    SessionWriteLock(session),
    RoomTransactionRunner(database),
    linkedSetOf<Policy>(
      reconcileWishesPolicy,
      UnlinkDeletedTrackPolicy(plans, planLinks, clock),
      RepointMergedPlaceStopsPolicy(tracks, placeStops),
      PlanItemsOfPlacePolicy(plans, planLinks, clock),
      RecycleUnusedPlacesPolicy(places, placeStops, planLinks, session),
      PlanHistoryProjection(planHistory),
    ),
  )
  val planEdit = PlanEditUseCase(unitOfWork, plans, planDrafts, planLinks, planHistory, clock)
  val mergePlaces = MergePlacesUseCase(unitOfWork, places, planLinks, session, clock)
  val deletePlace = DeletePlaceUseCase(unitOfWork, places, placeStops, session)

  /** 計画の読み出しと書き込みを、前の窓口と同じ形で呼ぶもの（テストを読みやすくするため）。 */
  val planWindow = PlanTestWindow(planQueries, planEdit)
}

/**
 * 計画の読み出し（[PlanQueries]）と書き込み（[PlanEditUseCase]）を 1 つにしたテストの窓口。
 * 計画の削除の取り消しの番号は、最後に消した 1 件を覚えておく（スナックバーと同じ）。
 */
class PlanTestWindow(private val queries: PlanQueries, val edit: PlanEditUseCase) : PlanQueries by queries {
  private var lastDeletion: UndoToken? = null

  suspend fun savePlan(detail: PlanDetail, draftId: Long?, unlinkTrackIds: Set<Long> = emptySet(), linkTrackIds: Set<Long> = emptySet()): Long = edit.savePlan(detail, draftId, unlinkTrackIds, linkTrackIds)

  suspend fun saveDraft(draftId: Long?, detail: PlanDetail, unlinkTrackIds: Set<Long> = emptySet(), linkTrackIds: Set<Long> = emptySet()): Long = edit.saveDraft(draftId, detail, unlinkTrackIds, linkTrackIds)

  suspend fun deleteDraft(draftId: Long) = edit.deleteDraft(draftId)

  suspend fun deletePlan(planId: Long) {
    lastDeletion = edit.deletePlan(planId)
  }

  suspend fun undoDeletePlan(): Boolean = lastDeletion?.let { edit.undoDeletePlan(it) } ?: false

  suspend fun linkTrack(planId: Long, trackId: Long, source: PlanTrackSource) = edit.linkTrack(planId, trackId, source)

  /** 計画の詳細で外して保存する（外すのは保存で入る）。 */
  suspend fun unlinkTrack(planId: Long, trackId: Long) {
    edit.savePlan(checkNotNull(queries.loadPlan(planId)), null, unlinkTrackIds = setOf(trackId))
  }

  suspend fun setPlanStatus(planId: Long, status: PlanStatus) = edit.setStatus(planId, status)

  suspend fun undoPlanStatus(planId: Long) = edit.undoStatus(planId)

  suspend fun turnOffCompletionPrompt(planId: Long) = edit.answerCompletion(planId, complete = false, stopAsking = true)
}

/** テストで時刻を進められる時計。 */
class MutableTestClock(var now: Instant = Instant.parse("2026-01-01T00:00:00Z")) : Clock() {
  override fun getZone(): ZoneId = ZoneOffset.UTC
  override fun withZone(zone: ZoneId?): Clock = this
  override fun instant(): Instant = now
}

/** 記録中の立ち寄りが無い [LiveStopRepository]（計画の読み出しが記録中の立ち寄りを重ねるのに使う。書き込みはテストでは呼ばない）。 */
object NoLiveStop : LiveStopRepository {
  override val currentStop: StateFlow<Stop?> = MutableStateFlow(null)
  override suspend fun updateStopsForTrack(trackId: Long, isFinal: Boolean) = unused()
  override suspend fun startLiveStop(
    trackId: Long,
    anchorLatitude: Double,
    anchorLongitude: Double,
    arrivalTime: Date,
    latitude: Double,
    longitude: Double,
    name: String?,
    googlePlaceId: String?,
    googleName: String?,
  ) = unused()
  override suspend fun updateLiveStopNote(trackId: Long, note: String?) = unused()
  override suspend fun updateLiveStopArrival(trackId: Long, arrivalTime: Date) = unused()
  override suspend fun dismissLiveStop(trackId: Long) = unused()
  private fun unused(): Nothing = error("テストでは使わない")
}
