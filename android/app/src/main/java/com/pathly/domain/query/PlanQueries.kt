package com.pathly.domain.query

import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 計画の読み出し（→ docs/specs/plans.md・adr/0050）。画面は計画の詳細を [loadPlan]・[loadDraft] で読み、編集は画面の中の写し（[PlanDetail]）で行う。
 * 書き込みは `com.pathly.domain.usecase.PlanEditUseCase`。
 */
interface PlanQueries {

  /** すべての計画と、一度も保存していない計画の下書き（並べ方は画面が決める）。 */
  fun observePlans(): Flow<List<PlanSummary>>

  /**
   * [placeId] の場所を使っている計画（同じ計画に何度入っていても 1 つ）。保存済みの行か下書きの行のどちらかにあれば入れ、
   * 一度も保存していない計画の下書きも入れる（→ docs/specs/plans.md の「計画で使っている場所」）。並べ方は画面が決める。
   */
  fun observePlansUsingPlace(placeId: Uuid): Flow<List<PlanUsingPlace>>

  /** 保存済みの計画。無ければ null。 */
  suspend fun loadPlan(planId: Uuid): PlanDetail?

  /**
   * 保存済みの計画を、行ごと変わるたびに流す（無ければ null）。計画の詳細が、開いている間にほかの画面で場所を消した・まとめたことに
   * 合わせるため（→ docs/specs/plans.md の「計画で使っている場所」）。
   */
  fun observePlanDetail(planId: Uuid): Flow<PlanDetail?>

  /** 下書き（[draftId] があればそれ、無ければ [planId] の計画の下書き）。無い・読めなければ null。 */
  suspend fun loadDraft(planId: Uuid, draftId: Uuid?): StoredPlanDraft?

  /** 計画の版と状態の変化（→ docs/specs/plans.md の「変更の履歴」）。計画が無ければ空。 */
  suspend fun loadHistory(planId: Uuid): PlanHistoryLog

  /** 場所の名前とアンカーの座標（id → 場所）。場所の行を名前・地図に出すのに使う。 */
  fun observePlanPlaces(): Flow<Map<Uuid, PlanPlace>>

  // ---- 計画と実績（→ docs/specs/plans.md の「計画と実績」） ----

  /** すべての経路の始まり（日付で自動に結び付く経路を求めるため）。 */
  fun observeTrackStarts(): Flow<List<TrackStart>>

  /** 経路で立ち寄った場所の組（「行った」を求めるため）。 */
  fun observeTrackVisits(): Flow<List<TrackVisit>>

  /** [planId] の計画に結び付いた経路。 */
  fun observePlanTracks(planId: Uuid): Flow<List<PlanTrackLink>>

  /** 経路が結び付いている計画の名前（経路の id → 計画の id と名前）。 */
  fun observeTrackPlans(): Flow<Map<Uuid, Pair<Uuid, String>>>

  /** 日付のある保存済みの計画（日付の重なりを見るため。中止の計画も入るので、見る側で外す）。 */
  fun observeDatedPlans(): Flow<List<PlanView>>

  /** 保存済みの計画（状態が変わると流れ直す。無ければ null）。 */
  fun observePlan(planId: Uuid): Flow<PlanView?>

  /** [date] が日付に入る保存済みの計画（記録の開始で聞くため。完了・中止の計画は入れない）。 */
  suspend fun loadPlansOn(date: LocalDate): List<PlanView>
}
