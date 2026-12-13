package com.pathly.data.repository

import androidx.test.core.app.ApplicationProvider
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.policy.AddRecordedStopPolicy
import com.pathly.domain.policy.AllocateStayPlacePolicy
import com.pathly.domain.policy.CloseFinishedTrackPolicy
import com.pathly.domain.policy.DiscardDeletedTrackRecordingPolicy
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.policy.PlanItemsOfPlacePolicy
import com.pathly.domain.policy.Policy
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.policy.ReleaseStayPlacePolicy
import com.pathly.domain.policy.RepointMergedPlaceRecordingPolicy
import com.pathly.domain.policy.RepointMergedPlaceStopsPolicy
import com.pathly.domain.policy.SmoothedPointsProjection
import com.pathly.domain.policy.UnlinkDeletedTrackPolicy
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.domain.usecase.MergePlacesUseCase
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.domain.usecase.RecordingUseCase
import com.pathly.domain.usecase.TrackEditUseCase
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 本物の Room で場所・経路・計画・記録中の集約の道（Unit of Work・集約の Repository・ポリシー）を組むためのテストの道具。
 * Hilt の組み立て（`di/UnitOfWorkModule`）と同じ組み合わせを手で作る。
 *
 * [session] は今の Repository（`StopRepositoryImpl` など）と同じものを渡す（ロックを 1 つにするため）。
 * [recordingQueries] を渡すと、計画の読み出しが重ねる記録中の立ち寄りを差し替えられる。
 */
class PlaceAggregateTestKit(
  database: PathlyDatabase,
  val session: SessionWriteLock = SessionWriteLock(),
  val clock: Clock = Clock.systemUTC(),
  recordingQueries: RecordingQueries? = null,
) {
  val places = RoomPlaceRepository(database.placeAggregateDao(), database.googlePlaceCategoryDao())
  val tracks = RoomTrackRepository(database.trackAggregateDao())
  val placeStops = RoomPlaceStopsQueries(database.placeAggregateDao())
  val reconcileWishesPolicy = ReconcileWishesPolicy(places, placeStops, clock)

  val recordings = RoomRecordingRepository(database.recordingDao())
  val recordedPoints = RoomRecordedPoints(database.gpsPointDao(), database.smoothedPointDao())

  // 名前を引く今の道（名前の解決で同じ施設の場所へまとめるときだけ Unit of Work を使う）。
  val placeOperations: PlaceOperations = PlaceOperations(
    database.placeDao(),
    database.placeResolutionDao(),
    database.googlePlaceDao(),
    database.googlePlaceCategoryDao(),
    PlacesNameResolver(ApplicationProvider.getApplicationContext()),
    { unitOfWork },
    { mergePlaces },
  )
  val stopPlaces = RoomStopPlaces(database.placeDao(), database.placeResolutionDao(), placeOperations)
  val allocation = PlaceAllocation(places, RoomPlaceAllocationQueries(database.placeAggregateDao()), clock)
  val recordingQueries: RecordingQueries = recordingQueries ?: RoomRecordingQueries(database.recordingDao(), placeOperations)

  val plans = RoomPlanRepository(database.planDao())
  val planDrafts = RoomPlanDraftRepository(database.planDao())
  val planQueries = RoomPlanQueries(database.planDao(), this.recordingQueries)
  val planLinks = RoomPlanLinkQueries(database.planDao())
  val planHistory = PlanHistory(database.planDao())

  val unitOfWork: UnitOfWork = UnitOfWork(
    session,
    RoomTransactionRunner(database),
    linkedSetOf<Policy>(
      reconcileWishesPolicy,
      UnlinkDeletedTrackPolicy(plans, planLinks, clock),
      RepointMergedPlaceStopsPolicy(tracks, placeStops),
      PlanItemsOfPlacePolicy(plans, planLinks, clock),
      RecycleUnusedPlacesPolicy(places, placeStops, planLinks, this.recordingQueries),
      PlanHistoryProjection(planHistory),
      SmoothedPointsProjection(recordedPoints),
      AllocateStayPlacePolicy(recordings, allocation),
      AddRecordedStopPolicy(tracks, allocation, clock),
      CloseFinishedTrackPolicy(tracks, clock),
      ReleaseStayPlacePolicy(places, placeStops, planLinks, this.recordingQueries),
      RepointMergedPlaceRecordingPolicy(recordings, this.recordingQueries),
      DiscardDeletedTrackRecordingPolicy(recordings),
    ),
  )
  val planEdit = PlanEditUseCase(unitOfWork, plans, planDrafts, planLinks, planHistory, clock)
  val mergePlaces: MergePlacesUseCase = MergePlacesUseCase(unitOfWork, places, planLinks, clock)
  val deletePlace = DeletePlaceUseCase(unitOfWork, places, placeStops, this.recordingQueries)
  val recording = RecordingUseCase(unitOfWork, tracks, recordings, recordedPoints, stopPlaces, planLinks, PlanCompletionUseCase(planQueries, planEdit), clock)
  val trackEdit = TrackEditUseCase(unitOfWork, tracks, clock)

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
