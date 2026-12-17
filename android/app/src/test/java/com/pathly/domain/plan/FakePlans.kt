package com.pathly.domain.plan

import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.newUuid
import com.pathly.testing.uuid
import java.time.Instant
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * テスト用の計画の集約の Repository（メモリ）。保存した姿を写しで持ち、読むたびに新しい写しを返す。id の無い計画・行には、保存のときに id を振る。
 * 本物の `plan_tracks` と同じく、1 つの経路が 2 つの計画に結び付いたら保存で落ちる（主キー）。
 */
class FakePlanRepository : PlanRepository {
  private val stored = linkedMapOf<PlanId, Plan>()

  operator fun get(id: Uuid): Plan? = stored[PlanId(id)]?.copy()

  val all: List<Plan> get() = stored.values.map { it.copy() }

  fun put(plan: Plan) {
    stored[plan.id] = plan.copy()
  }

  override suspend fun load(id: PlanId, access: UnitOfWork.Access): Plan? = stored[id]?.copy()

  override fun copyOf(aggregate: Plan): Plan = aggregate.copy()

  override suspend fun save(aggregate: Plan, stored: Plan?, access: UnitOfWork.Access) {
    val id = aggregate.id
    for (track in aggregate.tracks) {
      val owner = this.stored.values.firstOrNull { it.id != id && track.trackId in it.linkedTrackIds }
      check(owner == null) { "経路 ${track.trackId.value} はもう計画 ${owner?.id?.value} に結び付いている（主キー）" }
    }
    this.stored[id] = aggregate.copy()
  }

  /** 消したときに一緒に消えるもの（本物の CASCADE。版と状態の変化）。 */
  var onDelete: (PlanId) -> Unit = {}

  override suspend fun delete(id: PlanId, access: UnitOfWork.Access) {
    stored.remove(id)
    onDelete(id)
  }

  private fun Plan.copy(): Plan = Plan(
    id = id,
    content = content,
    status = status,
    statusChangedAt = statusChangedAt,
    completionPromptOff = completionPromptOff,
    tracks = tracks,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )
}

/** テスト用の計画の下書きの Repository（メモリ）。1 つの計画に下書きは 1 つ（本物の UNIQUE と同じく、2 つ目は保存で落ちる）。 */
class FakePlanDraftRepository : PlanDraftRepository {
  private val stored = linkedMapOf<PlanDraftId, PlanDraft>()

  operator fun get(id: Uuid): PlanDraft? = stored[PlanDraftId(id)]?.copy()

  val all: List<PlanDraft> get() = stored.values.map { it.copy() }

  override suspend fun load(id: PlanDraftId, access: UnitOfWork.Access): PlanDraft? = stored[id]?.copy()

  override fun copyOf(aggregate: PlanDraft): PlanDraft = aggregate.copy()

  override suspend fun save(aggregate: PlanDraft, stored: PlanDraft?, access: UnitOfWork.Access) {
    val id = aggregate.id
    val planId = aggregate.planId
    check(planId == null || this.stored.values.none { it.id != id && it.planId == planId }) { "計画 ${planId?.value} の下書きは 1 つだけ" }
    this.stored[id] = aggregate.copy()
  }

  override suspend fun delete(id: PlanDraftId, access: UnitOfWork.Access) {
    stored.remove(id)
  }

  private fun PlanDraft.copy(): PlanDraft = PlanDraft(id, planId, content, unlinkTrackIds, linkTrackIds, updatedAt)
}

/** テスト用の版と状態の変化（メモリ）。版は、計画の今の中身が最新の版と同じなら作らない（本物と同じ）。 */
class FakePlanHistoryWriter(private val plans: FakePlanRepository) : PlanHistoryWriter {
  data class Version(val id: Uuid, val planId: PlanId, val at: Instant, val reason: PlanVersionReason?, val content: PlanContent)

  data class StatusChange(val id: Uuid, val planId: PlanId, val transition: PlanStatusTransition, val versionId: Uuid?)

  val versions = mutableListOf<Version>()
  val statusChanges = mutableListOf<StatusChange>()
  private var nextId = 1L

  private fun nextUuid(): Uuid = uuid(nextId++)

  fun versionsOf(planId: Uuid): List<Version> = versions.filter { it.planId == PlanId(planId) }

  fun statusChangesOf(planId: Uuid): List<StatusChange> = statusChanges.filter { it.planId == PlanId(planId) }

  override suspend fun addVersion(planId: PlanId, at: Instant, reason: PlanVersionReason?): Uuid? {
    val content = plans[planId.value]?.content ?: return null
    val latest = versions.lastOrNull { it.planId == planId }
    if (latest != null && latest.content.sameAs(content)) return null
    return Version(nextUuid(), planId, at, reason, content).also { versions += it }.id
  }

  override suspend fun addStatusChange(planId: PlanId, transition: PlanStatusTransition, versionId: Uuid?): Uuid = StatusChange(nextUuid(), planId, transition, versionId).also { statusChanges += it }.id

  override suspend fun deleteVersions(versionIds: Collection<Uuid>) {
    versions.removeAll { it.id in versionIds }
  }

  override suspend fun deleteStatusChanges(changeIds: Collection<Uuid>) {
    statusChanges.removeAll { it.id in changeIds }
  }

  private class Kept(val versions: List<Version>, val statusChanges: List<StatusChange>) : PlanHistoryWriter.Snapshot

  override suspend fun snapshot(planId: PlanId): PlanHistoryWriter.Snapshot = Kept(versions.filter { it.planId == planId }, statusChanges.filter { it.planId == planId })

  override suspend fun restore(snapshot: PlanHistoryWriter.Snapshot) {
    val kept = snapshot as Kept
    versions += kept.versions
    statusChanges += kept.statusChanges
  }

  /** 計画を消したときの CASCADE（本物は DB が消す）。 */
  fun cascadeDelete(planId: PlanId) {
    versions.removeAll { it.planId == planId }
    statusChanges.removeAll { it.planId == planId }
  }
}

/** テスト用の、計画を書くときに引くつながり。偽の Repository から読む。 */
class FakePlanLinkQueries(
  private val plans: FakePlanRepository,
  private val drafts: FakePlanDraftRepository,
  /** 今もある経路（null ならどの経路もある）。 */
  var existingTrackIds: Set<TrackId>? = null,
) : PlanLinkQueries {
  override suspend fun loadPlanOfTrack(trackId: TrackId): PlanId? = plans.all.firstOrNull { trackId in it.linkedTrackIds }?.id

  override suspend fun loadDraftOfPlan(planId: PlanId): PlanDraftId? = drafts.all.firstOrNull { it.planId == planId }?.id

  override suspend fun loadExistingTracks(trackIds: Collection<TrackId>): Set<TrackId> = existingTrackIds?.let { known -> trackIds.filterTo(LinkedHashSet()) { it in known } } ?: trackIds.toSet()

  override suspend fun loadPlansUsingPlace(placeId: PlaceId): List<PlanId> = plans.all.filter { p -> p.content.items.any { it.placeId == placeId } }.mapNotNull { it.id }

  override suspend fun loadPlacesInPlans(placeIds: Collection<PlaceId>): Set<PlaceId> {
    val used = plans.all.flatMap { p -> p.content.items.mapNotNull { it.placeId } }.toSet()
    return placeIds.filterTo(LinkedHashSet()) { it in used }
  }
}

val P0: Instant = Instant.parse("2026-05-01T00:00:00Z")

/** [P0] から [minutes] 分後。 */
fun pat(minutes: Long): Instant = P0.plusSeconds(minutes * 60)

/** テスト用の行（場所の行。[placeId] が null なら予定の行）。 */
fun testItem(day: Int, position: Int, placeId: Uuid? = null, title: String? = null, id: Uuid? = null): PlanItem = PlanItem(id ?: newUuid(), day, position, placeId?.let(::PlaceId), title, null, null, null)

fun testContent(title: String = "鎌倉", dayCount: Int = 1, startDate: LocalDate? = null, items: List<PlanItem> = emptyList()): PlanContent = PlanContent(title, null, startDate, dayCount, items)

/** テスト用の計画（保存済み）。 */
fun testPlan(
  id: Uuid = uuid(1),
  content: PlanContent = testContent(),
  status: PlanStatus = PlanStatus.PLANNING,
  tracks: List<PlanTrack> = emptyList(),
  completionPromptOff: Boolean = false,
): Plan = Plan(PlanId(id), content, status, P0, completionPromptOff, tracks, P0, P0)
