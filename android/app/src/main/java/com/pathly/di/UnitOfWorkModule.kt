package com.pathly.di

import com.pathly.data.outbox.OutboxScheduler
import com.pathly.data.outbox.RoomOutbox
import com.pathly.data.outbox.WorkManagerOutboxScheduler
import com.pathly.data.places.GeocoderPlaceRegionLookup
import com.pathly.data.places.PlacesPlaceNameLookup
import com.pathly.data.repository.PlanHistory
import com.pathly.data.repository.RoomPlaceAllocationQueries
import com.pathly.data.repository.RoomPlaceNameQueries
import com.pathly.data.repository.RoomPlaceRepository
import com.pathly.data.repository.RoomPlaceStopsQueries
import com.pathly.data.repository.RoomPlanDraftRepository
import com.pathly.data.repository.RoomPlanRepository
import com.pathly.data.repository.RoomRecordedPoints
import com.pathly.data.repository.RoomRecordingQueries
import com.pathly.data.repository.RoomRecordingRepository
import com.pathly.data.repository.RoomTrackRepository
import com.pathly.data.repository.SessionWriteLock
import com.pathly.domain.place.PlaceNameLookup
import com.pathly.domain.place.PlaceRegionLookup
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.plan.PlanDraftRepository
import com.pathly.domain.plan.PlanHistoryWriter
import com.pathly.domain.plan.PlanRepository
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
import com.pathly.domain.policy.UnlinkDeletedTrackPolicy
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.query.PlaceNameQueries
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.Outbox
import com.pathly.domain.shared.WriteLock
import com.pathly.domain.track.TrackRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import java.time.Clock
import javax.inject.Singleton

/**
 * Unit of Work（`domain/shared/UnitOfWork`）と、その中で使う集約の Repository・クエリ・ポリシーを組み立てるもの。
 * ポリシーは、それぞれ `@Binds @IntoSet` でここに足す（Hilt の集合は順番を保証しないので、ポリシーは順番に頼らない）。
 *
 * 集約の Repository は読み出しの窓口（`domain/repository` の同じ名前のもの）と名前がぶつかるので、`RepositoryModule` ではなくここに置く。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class UnitOfWorkModule {

  @Binds
  @Singleton
  abstract fun bindWriteLock(sessionWriteLock: SessionWriteLock): WriteLock

  /** ポリシーの集合（1 つも無くても組み立てられるように宣言しておく）。 */
  @Multibinds
  abstract fun policies(): Set<Policy>

  @Binds
  @Singleton
  abstract fun bindPlaceRepository(repository: RoomPlaceRepository): PlaceRepository

  @Binds
  @Singleton
  abstract fun bindPlaceStopsQueries(queries: RoomPlaceStopsQueries): PlaceStopsQueries

  @Binds
  @Singleton
  abstract fun bindTrackRepository(repository: RoomTrackRepository): TrackRepository

  @Binds
  @Singleton
  abstract fun bindPlaceAllocationQueries(queries: RoomPlaceAllocationQueries): PlaceAllocationQueries

  @Binds
  @Singleton
  abstract fun bindPlanRepository(repository: RoomPlanRepository): PlanRepository

  @Binds
  @Singleton
  abstract fun bindPlanDraftRepository(repository: RoomPlanDraftRepository): PlanDraftRepository

  @Binds
  @Singleton
  abstract fun bindPlanHistoryWriter(history: PlanHistory): PlanHistoryWriter

  @Binds
  @IntoSet
  abstract fun bindReconcileWishesPolicy(policy: ReconcileWishesPolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindUnlinkDeletedTrackPolicy(policy: UnlinkDeletedTrackPolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindPlanHistoryProjection(projection: PlanHistoryProjection): Policy

  @Binds
  @IntoSet
  abstract fun bindRepointMergedPlaceStopsPolicy(policy: RepointMergedPlaceStopsPolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindPlanItemsOfPlacePolicy(policy: PlanItemsOfPlacePolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindRecycleUnusedPlacesPolicy(policy: RecycleUnusedPlacesPolicy): Policy

  @Binds
  @Singleton
  abstract fun bindRecordingRepository(repository: RoomRecordingRepository): RecordingRepository

  @Binds
  @Singleton
  abstract fun bindRecordedPoints(points: RoomRecordedPoints): RecordedPoints

  @Binds
  @Singleton
  abstract fun bindRecordingQueries(queries: RoomRecordingQueries): RecordingQueries

  @Binds
  @IntoSet
  abstract fun bindSmoothedPointsProjection(projection: SmoothedPointsProjection): Policy

  @Binds
  @IntoSet
  abstract fun bindAllocateStayPlacePolicy(policy: AllocateStayPlacePolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindAddRecordedStopPolicy(policy: AddRecordedStopPolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindCloseFinishedTrackPolicy(policy: CloseFinishedTrackPolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindReleaseStayPlacePolicy(policy: ReleaseStayPlacePolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindRepointMergedPlaceRecordingPolicy(policy: RepointMergedPlaceRecordingPolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindDiscardDeletedTrackRecordingPolicy(policy: DiscardDeletedTrackRecordingPolicy): Policy

  @Binds
  @Singleton
  abstract fun bindOutbox(outbox: RoomOutbox): Outbox

  @Binds
  @Singleton
  abstract fun bindOutboxScheduler(scheduler: WorkManagerOutboxScheduler): OutboxScheduler

  @Binds
  @Singleton
  abstract fun bindPlaceNameLookup(lookup: PlacesPlaceNameLookup): PlaceNameLookup

  @Binds
  @Singleton
  abstract fun bindPlaceRegionLookup(lookup: GeocoderPlaceRegionLookup): PlaceRegionLookup

  @Binds
  @Singleton
  abstract fun bindPlaceNameQueries(queries: RoomPlaceNameQueries): PlaceNameQueries

  @Binds
  @IntoSet
  abstract fun bindRequestPlaceNamePolicy(policy: RequestPlaceNamePolicy): Policy

  @Binds
  @IntoSet
  abstract fun bindRequestPlaceRegionPolicy(policy: RequestPlaceRegionPolicy): Policy

  companion object {
    /** 集約・ポリシーに渡す「今」（テストでは決まった時刻の Clock に差し替える）。 */
    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemUTC()
  }
}
