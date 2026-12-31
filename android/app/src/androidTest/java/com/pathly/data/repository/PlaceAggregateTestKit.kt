package com.pathly.data.repository

import androidx.test.core.app.ApplicationProvider
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.data.outbox.OutboxProcessor
import com.pathly.data.outbox.RoomOutbox
import com.pathly.data.photos.PhotoFiles
import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanTrackSource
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
import com.pathly.domain.policy.RequestPlaceNamePolicy
import com.pathly.domain.policy.RequestPlaceRegionPolicy
import com.pathly.domain.policy.SmoothedPointsProjection
import com.pathly.domain.policy.SyncOriginalsPolicy
import com.pathly.domain.policy.UnlinkDeletedTrackPolicy
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.toContent
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.domain.usecase.MergePlacesUseCase
import com.pathly.domain.usecase.PickedFacilityResolver
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.domain.usecase.RecordingUseCase
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.ResolvePlaceRegionUseCase
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.domain.usecase.TrackMaintenanceUseCase
import com.pathly.testing.savedId
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.uuid.Uuid

/**
 * 本物の Room で場所・経路・計画・記録中の集約の道（Unit of Work・集約の Repository・ポリシー）を組むためのテストの道具。
 * Hilt の組み立て（`di/UnitOfWorkModule`）と同じ組み合わせを手で作る。
 *
 * [session] を渡すと、ロックを外から持てる（ロックの外で通信していることを確かめるため）。
 * [recordingQueries] を渡すと、計画の読み出しが重ねる記録中の立ち寄りを差し替えられる。
 */
class PlaceAggregateTestKit(
  database: PathlyDatabase,
  val session: SessionWriteLock = SessionWriteLock(),
  val clock: Clock = Clock.systemUTC(),
  recordingQueries: RecordingQueries? = null,
) {
  val places = RoomPlaceRepository(database.placeAggregateDao(), database.googlePlaceCategoryDao())
  val tracks = RoomTrackRepository(database.trackAggregateDao(), database.trackPhotoDao())
  val placeStops = RoomPlaceStopsQueries(database.placeAggregateDao())
  val reconcileWishesPolicy = ReconcileWishesPolicy(places, placeStops, clock)

  val recordings = RoomRecordingRepository(database.recordingDao())
  val recordedPoints = RoomRecordedPoints(database.gpsPointDao(), database.smoothedPointDao())

  // 表示用の読み出し（記録中の立ち寄りの場所の表示名）。
  val placeOperations: PlaceOperations = PlaceOperations(database.placeDao(), database.googlePlaceDao())

  /** アウトボックス（本物の表）。処理の予約は数えるだけ（WorkManager を動かさない）。 */
  var outboxScheduled = 0
    private set
  val outbox = RoomOutbox(database.outboxDao(), clock, { outboxScheduled++ }, NoOriginalUploads)

  /** Places・Geocoder の偽物（通信しない。テストが答えを決める）。 */
  val nameLookup = FakePlaceNameLookup()
  val regionLookup = FakePlaceRegionLookup()
  val allocation = PlaceAllocation(places, RoomPlaceAllocationQueries(database.placeAggregateDao()), clock)
  val recordingQueries: RecordingQueries = recordingQueries ?: RoomRecordingQueries(database.recordingDao(), placeOperations)

  val plans = RoomPlanRepository(database.planDao())
  val planDrafts = RoomPlanDraftRepository(database.planDao())
  val planQueries = RoomPlanQueries(database.planDao(), this.recordingQueries)
  val planLinks = RoomPlanLinkQueries(database.planDao())
  val planHistory = PlanHistory(database.planDao())

  val photos = RoomPhotoStore(database.trackPhotoDao(), PhotoFiles(ApplicationProvider.getApplicationContext()), database.originalDao())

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
      SyncOriginalsPolicy(photos),
      AllocateStayPlacePolicy(recordings, allocation),
      AddRecordedStopPolicy(tracks, allocation, clock),
      CloseFinishedTrackPolicy(tracks, clock),
      ReleaseStayPlacePolicy(places, placeStops, planLinks, this.recordingQueries),
      RepointMergedPlaceRecordingPolicy(recordings, this.recordingQueries),
      DiscardDeletedTrackRecordingPolicy(recordings),
      RequestPlaceNamePolicy(places, placeStops),
      RequestPlaceRegionPolicy(),
    ),
    outbox,
  )

  /** 施設の検索（Places）の偽物。渡した ID → 返る施設（アイコンの ID と API の ID が違う場面を作る）。無ければ通信できないときと同じ null。 */
  val facilityDetails = mutableMapOf<String, PlaceSearchResult>()
  private val placeSearch = mockk<PlaceSearch> { coEvery { fetch(any()) } answers { facilityDetails[firstArg()] } }
  val facilities = PickedFacilityResolver(placeSearch, RoomPlaceAllocationQueries(database.placeAggregateDao()), unitOfWork, places)
  val planEdit = PlanEditUseCase(unitOfWork, plans, planDrafts, planLinks, planHistory, clock)
  val mergePlaces: MergePlacesUseCase = MergePlacesUseCase(unitOfWork, places, planLinks, clock)
  val deletePlace = DeletePlaceUseCase(unitOfWork, places, placeStops, this.recordingQueries)
  val recording = RecordingUseCase(unitOfWork, tracks, recordings, recordedPoints, planLinks, PlanCompletionUseCase(planQueries, planEdit), clock)
  val trackEdit = TrackEditUseCase(unitOfWork, tracks, places, allocation, placeStops, clock, facilities, photos)

  // 画面の読み出し（クエリ）と、起動時の作り直し。
  val trackQueries = RoomTrackQueries(database.gpsTrackDao(), database.gpsPointDao(), database.smoothedPointDao(), database.stopDao())
  val placeQueries = RoomPlaceQueries(database.wishlistFulfillmentDao(), database.placeDao(), database.googlePlaceDao(), database.stopDao())
  val trackMaintenance = TrackMaintenanceUseCase(unitOfWork, tracks, trackQueries, recordedPoints)
  val resolveName = ResolvePlaceNameUseCase(
    unitOfWork,
    places,
    nameLookup,
    RoomPlaceAllocationQueries(database.placeAggregateDao()),
    RoomPlaceNameQueries(database.placeDao()),
    mergePlaces,
    clock,
  )
  val resolveRegion = ResolvePlaceRegionUseCase(unitOfWork, places, regionLookup, clock)
  val outboxProcessor = OutboxProcessor(database.outboxDao(), resolveName, resolveRegion)

  /** 計画の読み出しと書き込みを、1 つの窓口の形で呼ぶもの（テストを読みやすくするため）。 */
  val planWindow = PlanTestWindow(planQueries, planEdit)
}

/**
 * 計画の読み出し（[PlanQueries]）と書き込み（[PlanEditUseCase]）を 1 つにしたテストの窓口。
 * 計画の削除の取り消しの番号は、最後に消した 1 件を覚えておく（スナックバーと同じ）。
 */
class PlanTestWindow(private val queries: PlanQueries, val edit: PlanEditUseCase) : PlanQueries by queries {
  private var lastDeletion: UndoToken? = null

  suspend fun savePlan(detail: PlanDetail, draftId: Uuid?, unlinkTrackIds: Set<Uuid> = emptySet(), linkTrackIds: Set<Uuid> = emptySet()): Uuid = edit.savePlan(detail.savedId, detail.toContent(), draftId, unlinkTrackIds, linkTrackIds)

  suspend fun saveDraft(draftId: Uuid?, detail: PlanDetail, unlinkTrackIds: Set<Uuid> = emptySet(), linkTrackIds: Set<Uuid> = emptySet()): Uuid = edit.saveDraft(draftId, detail.savedId, detail.toContent(), unlinkTrackIds, linkTrackIds)

  suspend fun deleteDraft(draftId: Uuid) = edit.deleteDraft(draftId)

  suspend fun deletePlan(planId: Uuid) {
    lastDeletion = edit.deletePlan(planId)
  }

  suspend fun undoDeletePlan(): Boolean = lastDeletion?.let { edit.undoDeletePlan(it) } ?: false

  suspend fun linkTrack(planId: Uuid, trackId: Uuid, source: PlanTrackSource) = edit.linkTrack(planId, trackId, source)

  /** 計画の詳細で外して保存する（外すのは保存で入る）。 */
  suspend fun unlinkTrack(planId: Uuid, trackId: Uuid) {
    savePlan(checkNotNull(queries.loadPlan(planId)), null, unlinkTrackIds = setOf(trackId))
  }

  suspend fun setPlanStatus(planId: Uuid, status: PlanStatus) = edit.setStatus(planId, status)

  suspend fun undoPlanStatus(planId: Uuid) = edit.undoStatus(planId)

  suspend fun turnOffCompletionPrompt(planId: Uuid) = edit.answerCompletion(planId, complete = false, stopAsking = true)
}

/** テストで時刻を進められる時計。 */
class MutableTestClock(var now: Instant = Instant.parse("2026-01-01T00:00:00Z")) : Clock() {
  override fun getZone(): ZoneId = ZoneOffset.UTC
  override fun withZone(zone: ZoneId?): Clock = this
  override fun instant(): Instant = now
}

/** テスト用の Places（通信しない）。[result] を返し、呼ばれた回数を数える。 */
class FakePlaceNameLookup : PlaceNameLookup {
  var result: PlaceNameLookup.Result = PlaceNameLookup.Result.NotAttempted
  var calls = 0
    private set

  override suspend fun lookup(at: Coordinate): PlaceNameLookup.Result {
    calls++
    return result
  }

  /** アイコンの ID で引いたときの答え（無い ID は見つからない）。 */
  val byMapPoi = mutableMapOf<String, PlaceNameLookup.Result>()

  override suspend fun lookupMapPoi(mapPoiId: String): PlaceNameLookup.Result = byMapPoi[mapPoiId] ?: PlaceNameLookup.Result.NoMatch
}

/** テスト用の Geocoder（通信しない）。 */
class FakePlaceRegionLookup : PlaceRegionLookup {
  var result: PlaceRegionLookup.Result = PlaceRegionLookup.Result.Failed

  override suspend fun lookup(at: Coordinate): PlaceRegionLookup.Result = result
}
