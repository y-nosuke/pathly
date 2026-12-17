package com.pathly.data.repository

import com.pathly.data.local.dao.PlanDao
import com.pathly.data.local.entity.PlanDraftEntity
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanItemEntity
import com.pathly.data.local.entity.PlanTrackEntity
import com.pathly.domain.plan.Plan
import com.pathly.domain.plan.PlanContent
import com.pathly.domain.plan.PlanDraft
import com.pathly.domain.plan.PlanDraftRepository
import com.pathly.domain.plan.PlanItem
import com.pathly.domain.plan.PlanRepository
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanTrack
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.newUuid
import java.time.LocalDate
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 計画の集約の Repository の実装（Room の `plans`・`plan_items`・`plan_tracks` → docs/designs/domain-model.md の「計画」）。
 *
 * - 保存は丸ごとの姿を書くが、**Unit of Work が渡す DB の今の姿と比べて、変わった行だけ書く**（DB を読み直さない）。
 *   行と結び付きは id で突き合わせる（取り消しで戻す行は、元の id のまま入れ直す）。
 * - 結び付きは、外すものを先に消してから足す（同じ書き込みの中で、ほかの計画から外した経路を結び付けるため）。
 * - Entity は今の列の型のまま。値オブジェクト・id の型との変換はここで行う。
 */
@Singleton
class RoomPlanRepository @Inject constructor(
  private val dao: PlanDao,
) : PlanRepository {

  override suspend fun load(id: PlanId, access: UnitOfWork.Access): Plan? = loadAll(listOf(id), access).firstOrNull()

  override suspend fun loadAll(ids: Collection<PlanId>, access: UnitOfWork.Access): List<Plan> {
    val planIds = ids.map { it.value }.distinct()
    if (planIds.isEmpty()) return emptyList()
    val plans = dao.getPlans(planIds)
    if (plans.isEmpty()) return emptyList()
    val found = plans.map { it.id }
    val items = dao.getItemsOf(found).groupBy { it.planId }
    val tracks = dao.getTracksOf(found).groupBy { it.planId }
    return plans.map { it.toPlan(items[it.id].orEmpty(), tracks[it.id].orEmpty().sortedBy { t -> t.trackId }) }
  }

  override fun copyOf(aggregate: Plan): Plan = with(aggregate) {
    Plan(id, content, status, statusChangedAt, completionPromptOff, tracks, createdAt, updatedAt)
  }

  override suspend fun save(aggregate: Plan, stored: Plan?, access: UnitOfWork.Access) {
    val planId = aggregate.id.value
    val entity = aggregate.toEntity(planId)
    when {
      // 新しい計画か、取り消しで消した計画を戻す（元の id のまま）。
      stored == null -> dao.insertPlan(entity)

      stored.toEntity(planId) != entity -> dao.updatePlan(entity)
    }
    saveItems(planId, aggregate.content.items, stored?.content?.items.orEmpty())
    saveTracks(planId, aggregate.tracks, stored?.tracks.orEmpty())
  }

  override suspend fun delete(id: PlanId, access: UnitOfWork.Access) {
    // 行・結び付き・版・状態の変化は CASCADE で消える（どれも計画の中か、書き足すだけの記録）。
    dao.deletePlan(id.value)
  }

  private suspend fun saveItems(planId: Uuid, now: List<PlanItem>, stored: List<PlanItem>) {
    val storedById = stored.associateBy { it.id }
    val kept = now.mapTo(HashSet()) { it.id }
    val removed = storedById.keys.filter { it !in kept }
    if (removed.isNotEmpty()) dao.deleteItems(removed)
    val changed = now.filter { it.id in storedById && it != storedById[it.id] }
    if (changed.isNotEmpty()) dao.updateItems(changed.map { it.toEntity(planId) })
    // DB に無い id（足した行・取り消しで戻す行）なら入れる。
    val added = now.filter { it.id !in storedById }
    if (added.isNotEmpty()) dao.insertItems(added.map { it.toEntity(planId) })
  }

  private suspend fun saveTracks(planId: Uuid, now: List<PlanTrack>, stored: List<PlanTrack>) {
    val storedById = stored.associateBy { it.trackId }
    val nowById = now.associateBy { it.trackId }
    val removed = storedById.keys.filter { it !in nowById }
    if (removed.isNotEmpty()) dao.deletePlanTracks(planId, removed.map { it.value })
    val changed = now.filter { it.trackId in storedById && it != storedById[it.trackId] }
    if (changed.isNotEmpty()) dao.updatePlanTracks(changed.map { it.toEntity(planId) })
    val added = now.filter { it.trackId !in storedById }
    if (added.isNotEmpty()) dao.insertPlanTracks(added.map { it.toEntity(planId) })
  }

  private fun PlanEntity.toPlan(items: List<PlanItemEntity>, tracks: List<PlanTrackEntity>): Plan = Plan(
    id = PlanId(id),
    content = PlanContent(
      title = title,
      note = note,
      startDate = startDate?.let { LocalDate.ofEpochDay(it) },
      dayCount = dayCount.coerceAtLeast(1),
      items = items.map { it.toItem() },
    ),
    status = PlanStatus.of(status),
    statusChangedAt = statusChangedAt.toInstant(),
    completionPromptOff = completionPromptOff,
    tracks = tracks.map { PlanTrack(TrackId(it.trackId), it.sourceOrManual()) },
    createdAt = createdAt.toInstant(),
    updatedAt = updatedAt.toInstant(),
  )

  private fun PlanItemEntity.toItem(): PlanItem = PlanItem(id, dayIndex, position, placeId?.let(::PlaceId), title, note, plannedTime, stayMinutes)

  private fun Plan.toEntity(id: Uuid): PlanEntity = PlanEntity(
    id = id,
    title = content.title,
    note = content.note,
    startDate = content.startDate?.toEpochDay(),
    dayCount = content.dayCount,
    createdAt = Date.from(createdAt),
    updatedAt = Date.from(updatedAt),
    status = status.name,
    statusChangedAt = Date.from(statusChangedAt),
    completionPromptOff = completionPromptOff,
  )

  private fun PlanItem.toEntity(planId: Uuid): PlanItemEntity = PlanItemEntity(
    id = id,
    planId = planId,
    dayIndex = dayIndex,
    position = position,
    placeId = placeId?.value,
    title = title,
    note = note,
    plannedTime = plannedTime,
    stayMinutes = stayMinutes,
  )

  private fun PlanTrack.toEntity(planId: Uuid): PlanTrackEntity = PlanTrackEntity(trackId = trackId.value, planId = planId, source = source.name)
}

/** 知らない値（先の版の書き出しなど）は手の結び付きとして扱う（日付を変えても外さない）。 */
internal fun PlanTrackEntity.sourceOrManual(): PlanTrackSource = PlanTrackSource.entries.firstOrNull { it.name == source } ?: PlanTrackSource.MANUAL

/**
 * 計画の下書きの集約の Repository の実装（Room の `plan_drafts`）。中身は `PlanDraftCodec` の JSON で持つ。
 * 読めない JSON（壊れた・知らない形）の下書きは、中身の無い下書きとして読む。画面の読み出しは無いものとして扱うが、
 * 書き込みでは上書き・削除できる必要がある（計画ごとに 1 つ・計画を消すときに一緒に消す）。
 */
@Singleton
class RoomPlanDraftRepository @Inject constructor(
  private val dao: PlanDao,
) : PlanDraftRepository {

  override suspend fun load(id: PlanDraftId, access: UnitOfWork.Access): PlanDraft? = loadAll(listOf(id), access).firstOrNull()

  override suspend fun loadAll(ids: Collection<PlanDraftId>, access: UnitOfWork.Access): List<PlanDraft> {
    val draftIds = ids.map { it.value }.distinct()
    if (draftIds.isEmpty()) return emptyList()
    return dao.getDrafts(draftIds).map { it.toDraft() }
  }

  override fun copyOf(aggregate: PlanDraft): PlanDraft = with(aggregate) {
    PlanDraft(id, planId, content, unlinkTrackIds, linkTrackIds, updatedAt)
  }

  override suspend fun save(aggregate: PlanDraft, stored: PlanDraft?, access: UnitOfWork.Access) {
    val entity = aggregate.toEntity(aggregate.id.value)
    if (stored == null) dao.insertDraft(entity) else dao.updateDraft(entity)
  }

  override suspend fun delete(id: PlanDraftId, access: UnitOfWork.Access) {
    dao.deleteDraft(id.value)
  }

  private fun PlanDraftEntity.toDraft(): PlanDraft {
    val content = PlanDraftCodec.decode(json) ?: PlanDraftCodec.Content(title = "", note = null, startDate = null, dayCount = 1, items = emptyList())
    return PlanDraft(
      id = PlanDraftId(id),
      planId = planId?.let(::PlanId),
      content = PlanContent(
        title = content.title,
        note = content.note,
        startDate = content.startDate?.let { LocalDate.ofEpochDay(it) },
        dayCount = content.dayCount,
        // 下書きは行の id を持たないので、読むたびに振る（保存すると計画の行は入れ直しになる。今までと同じ）。
        items = content.items.mapIndexed { index, item ->
          PlanItem(newUuid(), item.dayIndex, index, item.placeId?.let(::PlaceId), item.title, item.note, item.plannedTime, item.stayMinutes)
        },
      ),
      unlinkTrackIds = content.unlinkTrackIds.mapTo(LinkedHashSet(), ::TrackId),
      linkTrackIds = content.linkTrackIds.mapTo(LinkedHashSet(), ::TrackId),
      updatedAt = updatedAt.toInstant(),
    )
  }

  private fun PlanDraft.toEntity(id: Uuid): PlanDraftEntity = PlanDraftEntity(
    id = id,
    planId = planId?.value,
    json = PlanDraftCodec.encode(
      PlanDraftCodec.Content(
        title = content.title,
        note = content.note,
        startDate = content.startDate?.toEpochDay(),
        dayCount = content.dayCount,
        items = content.items.map { PlanDraftCodec.Item(it.dayIndex, it.placeId?.value, it.title, it.note, it.plannedTime, it.stayMinutes) },
        unlinkTrackIds = unlinkTrackIds.map { it.value }.sorted(),
        linkTrackIds = linkTrackIds.map { it.value }.sorted(),
      ),
    ),
    updatedAt = Date.from(updatedAt),
  )
}
