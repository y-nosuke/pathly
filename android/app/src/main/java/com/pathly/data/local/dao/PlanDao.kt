package com.pathly.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.pathly.data.local.entity.PlanDraftEntity
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanItemEntity
import com.pathly.data.local.entity.PlanItemPlaceRow
import com.pathly.data.local.entity.PlanItemWithPlace
import com.pathly.data.local.entity.PlanListRow
import com.pathly.data.local.entity.PlanPlaceRow
import com.pathly.data.local.entity.PlanStatusChangeEntity
import com.pathly.data.local.entity.PlanTrackEntity
import com.pathly.data.local.entity.PlanVersionEntity
import com.pathly.data.local.entity.TrackPlanRow
import com.pathly.data.local.entity.TrackStartRow
import com.pathly.data.local.entity.TrackVisitRow
import kotlinx.coroutines.flow.Flow
import java.util.Date
import kotlin.uuid.Uuid

/** 計画・計画の行・計画の下書き・手で結び付けた経路（→ adr/0050）・状態と変更の履歴（→ adr/0054）。 */
@Dao
abstract class PlanDao {

  // ---- 計画と実績（結び付いた経路・行った） ----

  /** 経路の始まり（gps_tracks だけを見るので、記録中に点が増えても流れ直さない）。 */
  @Query("SELECT id, startTime, isActive FROM gps_tracks")
  abstract fun observeTrackStarts(): Flow<List<TrackStartRow>>

  /** 経路で立ち寄った場所の組（同じ組は 1 つ）。 */
  @Query("SELECT DISTINCT trackId, placeId FROM stops")
  abstract fun observeTrackVisits(): Flow<List<TrackVisitRow>>

  @Query("SELECT * FROM plan_tracks")
  abstract fun observeAllPlanTracks(): Flow<List<PlanTrackEntity>>

  @Query("SELECT * FROM plan_tracks WHERE planId = :planId")
  abstract fun observePlanTracks(planId: Uuid): Flow<List<PlanTrackEntity>>

  @Query("SELECT * FROM plan_tracks WHERE planId = :planId")
  abstract suspend fun getPlanTracks(planId: Uuid): List<PlanTrackEntity>

  /** 経路が結び付いている計画とその名前。 */
  @Query("SELECT t.trackId AS trackId, t.planId AS planId, p.title AS title FROM plan_tracks t JOIN plans p ON p.id = t.planId")
  abstract fun observeTrackPlans(): Flow<List<TrackPlanRow>>

  /** 計画の場所の行が指す場所（一覧の「行った N/M」）。 */
  @Query("SELECT planId, placeId FROM plan_items WHERE placeId IS NOT NULL")
  abstract fun observeItemPlaces(): Flow<List<PlanItemPlaceRow>>

  /** 日付のある保存済みの計画（日付の重なり・記録の開始で聞く計画を見るため）。 */
  @Query("SELECT * FROM plans WHERE startDate IS NOT NULL")
  abstract fun observeDatedPlans(): Flow<List<PlanEntity>>

  @Query("SELECT * FROM plans WHERE startDate IS NOT NULL")
  abstract suspend fun getDatedPlans(): List<PlanEntity>

  @Query("SELECT * FROM plans")
  abstract suspend fun getAllPlans(): List<PlanEntity>

  @Query("SELECT * FROM plans WHERE id = :planId")
  abstract fun observePlan(planId: Uuid): Flow<PlanEntity?>

  /** 経路が結び付いている計画（無ければ null）。 */
  @Query("SELECT planId FROM plan_tracks WHERE trackId = :trackId")
  abstract suspend fun planIdOfTrack(trackId: Uuid): Uuid?

  // ---- 状態と変更の履歴（→ adr/0054） ----

  @Insert
  abstract suspend fun insertStatusChange(change: PlanStatusChangeEntity)

  @Insert
  abstract suspend fun insertVersion(version: PlanVersionEntity)

  /** 最新の版（無ければ null）。 */
  @Query("SELECT * FROM plan_versions WHERE planId = :planId ORDER BY createdAt DESC, id DESC LIMIT 1")
  abstract suspend fun latestVersion(planId: Uuid): PlanVersionEntity?

  @Query("SELECT * FROM plan_versions WHERE planId = :planId ORDER BY createdAt, id")
  abstract suspend fun getVersions(planId: Uuid): List<PlanVersionEntity>

  @Query("SELECT * FROM plan_status_changes WHERE planId = :planId ORDER BY changedAt, id")
  abstract suspend fun getStatusChanges(planId: Uuid): List<PlanStatusChangeEntity>

  @Query("DELETE FROM plan_versions WHERE id IN (:versionIds)")
  abstract suspend fun deleteVersions(versionIds: List<Uuid>)

  @Insert
  abstract suspend fun insertVersions(versions: List<PlanVersionEntity>)

  @Insert
  abstract suspend fun insertStatusChanges(changes: List<PlanStatusChangeEntity>)

  @Query("DELETE FROM plan_status_changes WHERE id IN (:changeIds)")
  abstract suspend fun deleteStatusChanges(changeIds: List<Uuid>)

  /**
   * 版を足す。[jsonFor] は最新の版の中身（無ければ null）を受けて、足す版の中身を返す（同じ中身なら null を返して作らない）。
   * 足した版の id（作らなければ null）。
   */
  @Transaction
  open suspend fun addVersion(planId: Uuid, createdAt: Date, reason: String?, jsonFor: (latest: String?) -> String?): Uuid? {
    val json = jsonFor(latestVersion(planId)?.json) ?: return null
    val version = PlanVersionEntity(planId = planId, createdAt = createdAt, reason = reason, json = json)
    insertVersion(version)
    return version.id
  }

  /** 結び付きを足す（1 つの経路は 1 つの計画にだけ。ほかの計画に付いていれば主キーで落ちる）。 */
  @Insert
  abstract suspend fun insertPlanTracks(links: List<PlanTrackEntity>)

  @Update
  abstract suspend fun updatePlanTracks(links: List<PlanTrackEntity>)

  @Query("DELETE FROM plan_tracks WHERE planId = :planId AND trackId IN (:trackIds)")
  abstract suspend fun deletePlanTracks(planId: Uuid, trackIds: List<Uuid>)

  @Query(
    "SELECT p.*, (SELECT COUNT(*) FROM plan_items i WHERE i.planId = p.id AND i.placeId IS NOT NULL) AS placeCount " +
      "FROM plans p",
  )
  abstract fun observePlans(): Flow<List<PlanListRow>>

  @Query("SELECT * FROM plan_drafts")
  abstract fun observeDrafts(): Flow<List<PlanDraftEntity>>

  @Query("SELECT * FROM plans WHERE id = :planId")
  abstract suspend fun getPlan(planId: Uuid): PlanEntity?

  /** 計画の行（日・順番どおり）。場所の行には名前とアンカーの座標を添える。 */
  @Query(
    "SELECT i.*, p.name AS placeName, g.name AS googleName, g.address AS googleAddress, " +
      "p.latitude AS placeLatitude, p.longitude AS placeLongitude " +
      "FROM plan_items i " +
      "LEFT JOIN places p ON p.id = i.placeId " +
      "LEFT JOIN google_places g ON g.placeId = i.placeId " +
      "WHERE i.planId = :planId ORDER BY i.dayIndex, i.position, i.id",
  )
  abstract suspend fun getItemsWithPlace(planId: Uuid): List<PlanItemWithPlace>

  /** [getItemsWithPlace] と同じ行を、変わるたびに流す（計画の詳細が、ほかの画面での変化に合わせるため）。 */
  @Query(
    "SELECT i.*, p.name AS placeName, g.name AS googleName, g.address AS googleAddress, " +
      "p.latitude AS placeLatitude, p.longitude AS placeLongitude " +
      "FROM plan_items i " +
      "LEFT JOIN places p ON p.id = i.placeId " +
      "LEFT JOIN google_places g ON g.placeId = i.placeId " +
      "WHERE i.planId = :planId ORDER BY i.dayIndex, i.position, i.id",
  )
  abstract fun observeItemsWithPlace(planId: Uuid): Flow<List<PlanItemWithPlace>>

  @Query("SELECT * FROM plan_items WHERE planId = :planId ORDER BY dayIndex, position, id")
  abstract suspend fun getItems(planId: Uuid): List<PlanItemEntity>

  /** [placeId] の場所の行がある計画（場所をまとめた・消したとき、行を直す計画）。 */
  @Query("SELECT DISTINCT planId FROM plan_items WHERE placeId = :placeId")
  abstract suspend fun planIdsUsingPlace(placeId: Uuid): List<Uuid>

  /** [placeIds] のうち、どれかの計画の行にある場所。 */
  @Query("SELECT DISTINCT placeId FROM plan_items WHERE placeId IN (:placeIds)")
  abstract suspend fun placeIdsInPlans(placeIds: List<Uuid>): List<Uuid>

  /** 場所の名前とアンカーの座標（下書きの行を場所に結び付けるため）。 */
  @Query(
    "SELECT p.id AS id, p.name AS placeName, g.name AS googleName, g.address AS googleAddress, " +
      "p.latitude AS latitude, p.longitude AS longitude " +
      "FROM places p LEFT JOIN google_places g ON g.placeId = p.id",
  )
  abstract fun observePlaces(): Flow<List<PlanPlaceRow>>

  /** 場所を使っている計画の数（同じ計画に 2 回入っていても 1 と数える）。 */
  @Query("SELECT COUNT(DISTINCT planId) FROM plan_items WHERE placeId = :placeId")
  abstract suspend fun countPlansUsingPlace(placeId: Uuid): Int

  @Insert
  abstract suspend fun insertPlan(plan: PlanEntity)

  @Update
  abstract suspend fun updatePlan(plan: PlanEntity)

  @Query("DELETE FROM plans WHERE id = :planId")
  abstract suspend fun deletePlan(planId: Uuid)

  @Insert
  abstract suspend fun insertItem(item: PlanItemEntity)

  @Insert
  abstract suspend fun insertItems(items: List<PlanItemEntity>)

  @Update
  abstract suspend fun updateItems(items: List<PlanItemEntity>)

  @Query("DELETE FROM plan_items WHERE id IN (:itemIds)")
  abstract suspend fun deleteItems(itemIds: List<Uuid>)

  // ---- 計画の集約（`RoomPlanRepository`）がまとめて読む ----

  @Query("SELECT * FROM plans WHERE id IN (:planIds)")
  abstract suspend fun getPlans(planIds: List<Uuid>): List<PlanEntity>

  @Query("SELECT * FROM plan_items WHERE planId IN (:planIds) ORDER BY planId, dayIndex, position, id")
  abstract suspend fun getItemsOf(planIds: List<Uuid>): List<PlanItemEntity>

  @Query("SELECT * FROM plan_tracks WHERE planId IN (:planIds)")
  abstract suspend fun getTracksOf(planIds: List<Uuid>): List<PlanTrackEntity>

  // ---- 下書き ----

  @Query("SELECT * FROM plan_drafts WHERE id = :draftId")
  abstract suspend fun getDraft(draftId: Uuid): PlanDraftEntity?

  @Query("SELECT * FROM plan_drafts WHERE planId = :planId")
  abstract suspend fun getDraftOfPlan(planId: Uuid): PlanDraftEntity?

  @Query("SELECT * FROM plan_drafts WHERE id IN (:draftIds)")
  abstract suspend fun getDrafts(draftIds: List<Uuid>): List<PlanDraftEntity>

  @Insert
  abstract suspend fun insertDraft(draft: PlanDraftEntity)

  @Update
  abstract suspend fun updateDraft(draft: PlanDraftEntity)

  @Query("DELETE FROM plan_drafts WHERE id = :draftId")
  abstract suspend fun deleteDraft(draftId: Uuid)

  /** [trackIds] のうち、今もある経路。 */
  @Query("SELECT id FROM gps_tracks WHERE id IN (:trackIds)")
  abstract suspend fun existingTrackIds(trackIds: List<Uuid>): List<Uuid>
}
