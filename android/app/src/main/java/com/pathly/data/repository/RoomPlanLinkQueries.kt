package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import javax.inject.Inject
import javax.inject.Singleton

/** [PlanLinkQueries] の Room の実装。DAO だけに依存する（Unit of Work から組み立てるポリシーが使うため）。 */
@Singleton
class RoomPlanLinkQueries @Inject constructor(private val planDao: PlanDao) : PlanLinkQueries {

  override suspend fun loadPlanOfTrack(trackId: TrackId): PlanId? = planDao.planIdOfTrack(trackId.value)?.let(::PlanId)

  override suspend fun loadDraftOfPlan(planId: PlanId): PlanDraftId? = planDao.getDraftOfPlan(planId.value)?.id?.let(::PlanDraftId)

  override suspend fun loadExistingTracks(trackIds: Collection<TrackId>): Set<TrackId> = if (trackIds.isEmpty()) emptySet() else planDao.existingTrackIds(trackIds.map { it.value }).mapTo(LinkedHashSet(), ::TrackId)

  override suspend fun loadPlansUsingPlace(placeId: PlaceId): List<PlanId> = planDao.planIdsUsingPlace(placeId.value).map(::PlanId)

  override suspend fun loadPlacesInPlans(placeIds: Collection<PlaceId>): Set<PlaceId> {
    val ids = placeIds.map { it.value }.distinct()
    if (ids.isEmpty()) return emptySet()
    // IN (...) に渡す値の数を、SQLite の変数の上限より十分小さく分ける。
    return ids.chunked(500).flatMap { planDao.placeIdsInPlans(it) }.mapTo(LinkedHashSet(), ::PlaceId)
  }
}
