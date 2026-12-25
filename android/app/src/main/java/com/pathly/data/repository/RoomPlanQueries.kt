package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanItemWithPlace
import com.pathly.data.local.entity.PlanPlaceRow
import com.pathly.data.local.entity.PlanTrackEntity
import com.pathly.data.local.entity.TrackStartRow
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanVersionReason
import com.pathly.domain.query.PlanActuals
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanStatusChange
import com.pathly.domain.query.PlanStatusRules
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanTrackLink
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.PlanVersion
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.StoredPlanDraft
import com.pathly.domain.query.TrackStart
import com.pathly.domain.query.TrackVisit
import com.pathly.domain.query.normalized
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.newUuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 計画の読み出しの実装（→ [PlanQueries]）。書き込みは計画の集約（`RoomPlanRepository`）が行う。
 */
@Singleton
class RoomPlanQueries @Inject constructor(
  private val planDao: PlanDao,
  // 記録中の「立ち寄り中」も「行った」に数える（立ち寄った時点で付くように → docs/specs/plans.md の「行った」）。
  private val recordingQueries: RecordingQueries,
) : PlanQueries {

  override fun observePlans(): Flow<List<PlanSummary>> = observeListedPlans().map { listed -> listed.map { it.summary } }

  override fun observePlansUsingPlace(placeId: Uuid): Flow<List<PlanUsingPlace>> = observeListedPlans()
    .map { listed ->
      listed.mapNotNull { plan ->
        // 下書きで外していても、保存済みの行にある間は使っている（場所を消すと、その行も消える）。
        val days = plan.itemPlaces.daysOf(placeId).ifEmpty { plan.savedItemPlaces.daysOf(placeId) }
        if (days.isEmpty()) null else PlanUsingPlace(plan.summary, days)
      }
    }
    .distinctUntilChanged()

  private fun List<ItemPlace>.daysOf(placeId: Uuid): List<Int> = filter { it.placeId == placeId }.map { it.dayIndex }.distinct().sorted()

  private fun observeListedPlans(): Flow<List<ListedPlan>> {
    val base = combine(planDao.observePlans(), planDao.observeDrafts(), planDao.observePlaces(), planDao.observeItemPlaces()) { rows, drafts, places, itemPlaces ->
      // 下書きの場所の数は、今もある場所だけ数える（開くと消えた場所の行は落ちるため）。
      val placeIds = places.mapTo(HashSet()) { it.id }
      val itemPlacesByPlan = itemPlaces.groupBy({ it.planId }, { ItemPlace(it.placeId, it.dayIndex) })
      val draftsByPlan = drafts.filter { it.planId != null }.associateBy { it.planId }
      val saved = rows.map { row ->
        val savedPlaces = itemPlacesByPlan[row.plan.id].orEmpty()
        val draft = draftsByPlan[row.plan.id]
        val content = draft?.let { PlanDraftCodec.decode(it.json) }
        if (draft != null && content != null) {
          // 下書きがあれば、名前・日付・場所の数は下書きのもの（開くと下書きの続きから始まるため）。
          val draftPlaces = content.placesIn(placeIds)
          ListedPlan(PlanSummary(content.toPlan(row.plan.id, row.plan.createdAt, draft.updatedAt).withStatusOf(row.plan), draftPlaces.size, draft.id), draftPlaces, savedPlaces)
        } else {
          ListedPlan(PlanSummary(row.plan.toPlan(), row.placeCount), savedPlaces, savedPlaces)
        }
      }
      val unsaved = drafts.filter { it.planId == null }.mapNotNull { draft ->
        val content = PlanDraftCodec.decode(draft.json) ?: return@mapNotNull null
        val draftPlaces = content.placesIn(placeIds)
        ListedPlan(PlanSummary(content.toPlan(Uuid.NIL, draft.updatedAt, draft.updatedAt), draftPlaces.size, draft.id), draftPlaces)
      }
      saved + unsaved
    }
    // 行った・記録中は保存せず、結び付いた経路（plan_tracks）からここで求める（→ adr/0050）。
    return combine(base, planDao.observeTrackStarts(), planDao.observeAllPlanTracks(), observeTrackVisits()) { listed, startRows, links, visits ->
      val tracks = startRows.map { it.toTrackStart() }
      val linkedByPlan = links.groupBy({ it.planId }, { it.trackId })
      val zone = ZoneId.systemDefault()
      listed.map { row ->
        val summary = row.summary
        // 一度も保存していない計画には結び付かない。
        val linked = if (summary.plan.isSaved) linkedByPlan[summary.plan.id].orEmpty().toSet() else emptySet()
        val visited = PlanActuals.visitedPlaceIds(linked, visits)
        val plan = summary.plan
        val linkedStarts = tracks.filter { it.trackId in linked }
        val withActuals = summary.copy(
          linkedTrackCount = linked.size,
          visitedCount = PlanActuals.visitedItemCount(row.itemPlaces.map { it.placeId }, visited),
          isRecording = PlanActuals.recordingTrackId(linked, tracks) != null,
          // 「終わった」の並び: 最後の日（日付なしは結び付いた経路の最後の日）、どちらも無ければ状態が変わった日。
          lastDay = PlanStatusRules.lastDay(plan, linkedStarts, zone)
            ?: plan.statusChangedAt?.toInstant()?.atZone(zone)?.toLocalDate(),
          tripLastDay = PlanStatusRules.tripLastDay(plan, linkedStarts, zone),
        )
        row.copy(summary = withActuals)
      }
    }
  }

  /**
   * 一覧の 1 行と、その場所の行（「行った N/M」・場所を使っている計画を求めるため）。
   * [itemPlaces] は一覧に出す中身（下書きがあれば下書き）、[savedItemPlaces] は保存済みの中身の場所の行（一度も保存していなければ空）。
   */
  private data class ListedPlan(val summary: PlanSummary, val itemPlaces: List<ItemPlace>, val savedItemPlaces: List<ItemPlace> = emptyList())

  /** 場所の行が指す場所と、その行が何日目か。 */
  private data class ItemPlace(val placeId: Uuid, val dayIndex: Int)

  /** 下書きの場所の行のうち、今もある場所（[placeIds]）のもの。 */
  private fun PlanDraftCodec.Content.placesIn(placeIds: Set<Uuid>): List<ItemPlace> = items.mapNotNull { item ->
    item.placeId?.takeIf { it in placeIds }?.let { ItemPlace(it, item.dayIndex.coerceIn(1, dayCount)) }
  }

  override fun observeTrackStarts(): Flow<List<TrackStart>> = planDao.observeTrackStarts().map { rows -> rows.map { it.toTrackStart() } }

  /** 確定した立ち寄りと、記録中の「立ち寄り中」。 */
  override fun observeTrackVisits(): Flow<List<TrackVisit>> = combine(planDao.observeTrackVisits(), recordingQueries.observeCurrentStop()) { rows, live ->
    rows.map { TrackVisit(it.trackId, it.placeId) } + listOfNotNull(live?.let { TrackVisit(it.trackId, it.place.id) })
  }

  override fun observePlanTracks(planId: Uuid): Flow<List<PlanTrackLink>> = planDao.observePlanTracks(planId).map { rows -> rows.map { it.toLink() } }

  override fun observeTrackPlans(): Flow<Map<Uuid, Pair<Uuid, String>>> = planDao.observeTrackPlans().map { rows -> rows.associate { it.trackId to (it.planId to it.title) } }

  override fun observeDatedPlans(): Flow<List<PlanView>> = planDao.observeDatedPlans().map { rows -> rows.map { it.toPlan() } }

  override fun observePlan(planId: Uuid): Flow<PlanView?> = planDao.observePlan(planId).map { it?.toPlan() }

  // 完了・中止の計画は記録の開始で聞く候補にしない（→ docs/specs/plans.md の「記録の開始で聞く」）。
  override suspend fun loadPlansOn(date: LocalDate): List<PlanView> = planDao.getDatedPlans().map { it.toPlan() }
    .filter { it.status != PlanStatus.DONE && it.status != PlanStatus.CANCELLED && PlanActuals.covers(it, date) }

  override suspend fun loadPlan(planId: Uuid): PlanDetail? {
    val plan = planDao.getPlan(planId) ?: return null
    return PlanDetail(plan.toPlan(), planDao.getItemsWithPlace(planId).map { it.toPlanItem() })
  }

  // 見出しと行は別の流れなので、どちらかが変わったら両方を読み直す（片方だけ新しい組を流さないように）。
  override fun observePlanDetail(planId: Uuid): Flow<PlanDetail?> = combine(planDao.observePlan(planId), planDao.observeItemsWithPlace(planId)) { _, _ -> }
    .map { loadPlan(planId) }
    .distinctUntilChanged()

  override suspend fun loadHistory(planId: Uuid): PlanHistoryLog {
    val plan = planDao.getPlan(planId)?.toPlan() ?: return PlanHistoryLog()
    val versions = planDao.getVersions(planId).map { entity ->
      PlanVersion(
        id = entity.id,
        createdAt = entity.createdAt,
        reason = entity.reason?.let { name -> PlanVersionReason.entries.firstOrNull { it.name == name } },
        detail = PlanVersionCodec.decode(entity.json)?.let { PlanVersionCodec.toDetail(it, plan) },
      )
    }
    val changes = planDao.getStatusChanges(planId).map {
      PlanStatusChange(it.id, it.changedAt, PlanStatus.of(it.status), PlanStatusReason.of(it.reason), it.versionId)
    }
    return PlanHistoryLog(versions, changes)
  }

  override suspend fun loadDraft(planId: Uuid, draftId: Uuid?): StoredPlanDraft? {
    val draft = (if (draftId != null) planDao.getDraft(draftId) else null)
      ?: (if (planId != Uuid.NIL) planDao.getDraftOfPlan(planId) else null)
      ?: return null
    val content = PlanDraftCodec.decode(draft.json) ?: return null
    val places = observePlanPlaces().first()
    val ownerId = draft.planId ?: Uuid.NIL
    val createdAt = draft.planId?.let { planDao.getPlan(it)?.createdAt } ?: draft.updatedAt
    val items = content.items.mapIndexedNotNull { index, item ->
      // 下書きの後で消された場所の行は落とす（場所が無いと名前も座標も出せない）。
      val place = item.placeId?.let { places[it] ?: return@mapIndexedNotNull null }
      PlanItemView(newUuid(), ownerId, item.dayIndex.coerceIn(1, content.dayCount), index, place, item.title, item.note, item.plannedTime, item.stayMinutes)
    }
    return StoredPlanDraft(
      draft.id,
      PlanDetail(content.toPlan(ownerId, createdAt, draft.updatedAt), items).normalized(),
      draft.updatedAt,
      content.unlinkTrackIds.toSet(),
      content.linkTrackIds.toSet(),
    )
  }

  override fun observePlanPlaces(): Flow<Map<Uuid, PlanPlace>> = planDao.observePlaces().map { rows -> rows.associate { it.id to it.toPlanPlace() } }
}

private fun PlanDraftCodec.Content.toPlan(id: Uuid, createdAt: Date, updatedAt: Date): PlanView = PlanView(
  id = id,
  title = title,
  note = note,
  startDate = startDate?.let { LocalDate.ofEpochDay(it) },
  dayCount = dayCount,
  createdAt = createdAt,
  updatedAt = updatedAt,
)

internal fun PlanEntity.toPlan(): PlanView = PlanView(
  id = id,
  title = title,
  note = note,
  startDate = startDate?.let { LocalDate.ofEpochDay(it) },
  dayCount = dayCount.coerceAtLeast(1),
  createdAt = createdAt,
  updatedAt = updatedAt,
  status = PlanStatus.of(status),
  statusChangedAt = statusChangedAt,
  completionPromptOff = completionPromptOff,
)

/** 下書きから作った計画に、保存済みの計画の状態を添える（状態は下書きに入れない → adr/0054）。 */
private fun PlanView.withStatusOf(entity: PlanEntity): PlanView = copy(
  status = PlanStatus.of(entity.status),
  statusChangedAt = entity.statusChangedAt,
  completionPromptOff = entity.completionPromptOff,
)

/** 表示名は場所と同じ順（自分の名前 → Google 名 → 住所 → 座標 → Place.displayName）。座標はアンカー。 */
private fun placeName(name: String?, googleName: String?, googleAddress: String?, latitude: Double, longitude: Double): String = name ?: googleName ?: googleAddress ?: String.format(Locale.US, "%.5f, %.5f", latitude, longitude)

private fun PlanPlaceRow.toPlanPlace(): PlanPlace = PlanPlace(id, placeName(placeName, googleName, googleAddress, latitude, longitude), latitude, longitude)

internal fun PlanItemWithPlace.toPlanItem(): PlanItemView {
  val placeId = item.placeId
  val place = if (placeId != null && placeLatitude != null && placeLongitude != null) {
    PlanPlace(placeId, placeName(placeName, googleName, googleAddress, placeLatitude, placeLongitude), placeLatitude, placeLongitude)
  } else {
    null
  }
  return PlanItemView(
    id = item.id,
    planId = item.planId,
    dayIndex = item.dayIndex,
    position = item.position,
    place = place,
    title = item.title,
    note = item.note,
    plannedTime = item.plannedTime,
    stayMinutes = item.stayMinutes,
  )
}

private fun TrackStartRow.toTrackStart(): TrackStart = TrackStart(id, startTime, isActive)

private fun PlanTrackEntity.toLink(): PlanTrackLink = PlanTrackLink(trackId = trackId, planId = planId, source = sourceOrManual())
