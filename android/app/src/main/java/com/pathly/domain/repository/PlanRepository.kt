package com.pathly.domain.repository

import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanHistoryLog
import com.pathly.domain.model.PlanPlace
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanSummary
import com.pathly.domain.model.PlanTrackLink
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.StoredPlanDraft
import com.pathly.domain.model.TrackStart
import com.pathly.domain.model.TrackVisit
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * 計画（→ docs/specs/plans.md・adr/0050）。編集は画面の中の下書き（[PlanDetail]）で行い、
 * 「保存」で [savePlan]、「下書きに残す」で [saveDraft] する。
 */
interface PlanRepository {

  /** すべての計画と、一度も保存していない計画の下書き（並べ方は画面が決める）。 */
  fun observePlans(): Flow<List<PlanSummary>>

  /** 保存済みの計画。無ければ null。 */
  suspend fun loadPlan(planId: Long): PlanDetail?

  /** 下書き（[draftId] があればそれ、無ければ [planId] の計画の下書き）。無い・読めなければ null。 */
  suspend fun loadDraft(planId: Long, draftId: Long?): StoredPlanDraft?

  /**
   * 下書きに残す（[draftId] があれば上書き）。下書きの id を返す。
   * [unlinkTrackIds]・[linkTrackIds] は外す・結び付ける予定の経路（保存したときに入るので、下書きにも持つ）。
   */
  suspend fun saveDraft(draftId: Long?, detail: PlanDetail, unlinkTrackIds: Set<Long> = emptySet(), linkTrackIds: Set<Long> = emptySet()): Long

  suspend fun deleteDraft(draftId: Long)

  /**
   * 計画を保存する（新しければ作る）。[draftId] の下書きは消し、[linkTrackIds] の経路は手で結び付け（ほかの計画に付いていれば付け替え）、
   * [unlinkTrackIds] の結び付きは外す。保存した計画の id を返す。
   * 中身が前の版と違えば版を残し、状態を求め直す（→ docs/specs/plans.md の「変更の履歴」）。
   */
  suspend fun savePlan(detail: PlanDetail, draftId: Long?, unlinkTrackIds: Set<Long> = emptySet(), linkTrackIds: Set<Long> = emptySet()): Long

  /** 計画の版と状態の変化（→ docs/specs/plans.md の「変更の履歴」）。計画が無ければ空。 */
  suspend fun loadHistory(planId: Long): PlanHistoryLog

  /** 計画を消す（下書きも）。直前の 1 件だけ [undoDeletePlan] で戻せる。 */
  suspend fun deletePlan(planId: Long)

  suspend fun undoDeletePlan(): Boolean

  /** 場所の名前とアンカーの座標（id → 場所）。場所の行を名前・地図に出すのに使う。 */
  fun observePlanPlaces(): Flow<Map<Long, PlanPlace>>

  // ---- 計画と実績（→ docs/specs/plans.md の「計画と実績」） ----

  /** すべての経路の始まり（日付で自動に結び付く経路を求めるため）。 */
  fun observeTrackStarts(): Flow<List<TrackStart>>

  /** 経路で立ち寄った場所の組（「行った」を求めるため）。 */
  fun observeTrackVisits(): Flow<List<TrackVisit>>

  /** [planId] の計画に結び付いた経路。 */
  fun observePlanTracks(planId: Long): Flow<List<PlanTrackLink>>

  /** 経路が結び付いている計画の名前（経路の id → 計画の id と名前）。 */
  fun observeTrackPlans(): Flow<Map<Long, Pair<Long, String>>>

  /** 日付のある保存済みの計画（日付の重なりを見るため。中止の計画も入るので、見る側で外す）。 */
  fun observeDatedPlans(): Flow<List<Plan>>

  /** 保存済みの計画（状態が変わると流れ直す。無ければ null）。 */
  fun observePlan(planId: Long): Flow<Plan?>

  /** [date] が日付に入る保存済みの計画（記録の開始で聞くため。完了・中止の計画は入れない）。 */
  suspend fun plansOn(date: LocalDate): List<Plan>

  // ---- 計画の状態（→ docs/specs/plans.md の「計画の状態」） ----

  /** 手で完了・中止にする（保存を待たず、すぐ入る）。 */
  suspend fun setPlanStatus(planId: Long, status: PlanStatus)

  /** 完了・中止を取り消す（自動の状態を求め直す）。 */
  suspend fun undoPlanStatus(planId: Long)

  /** 「完了にしますか？」を、この計画ではもう聞かない（→ docs/specs/plans.md の「完了にするか聞く」）。 */
  suspend fun turnOffCompletionPrompt(planId: Long)

  /** 経路を結び付ける（すぐ入る。記録の開始で使う。ほかの計画に結び付いていれば付け替える）。計画の詳細での結び付けは [savePlan] で入る。 */
  suspend fun linkTrack(planId: Long, trackId: Long, source: PlanTrackSource)

  /** 結び付きを外す。 */
  suspend fun unlinkTrack(planId: Long, trackId: Long)

  /** [trackId] の経路が結び付いた計画（無ければ null）。経路を消す前に引く（#366 までのつなぎ）。 */
  suspend fun planIdOfTrack(trackId: Long): Long?

  /** 経路を消した後に、結び付いていた計画の状態を求め直す（#366 で `TrackDeleted` のポリシーにするまでのつなぎ）。 */
  suspend fun recomputeAfterTrackDeleted(planId: Long)
}
