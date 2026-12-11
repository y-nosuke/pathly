package com.pathly.domain.query

import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanHistoryLog
import com.pathly.domain.model.PlanPlace
import com.pathly.domain.model.PlanSummary
import com.pathly.domain.model.PlanTrackLink
import com.pathly.domain.model.StoredPlanDraft
import com.pathly.domain.model.TrackStart
import com.pathly.domain.model.TrackVisit
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * 計画の読み出し（→ docs/specs/plans.md・adr/0050）。画面は計画の詳細を [loadPlan]・[loadDraft] で読み、編集は画面の中の写し（[PlanDetail]）で行う。
 * 書き込みは `com.pathly.domain.usecase.PlanEditUseCase`。
 */
interface PlanQueries {

  /** すべての計画と、一度も保存していない計画の下書き（並べ方は画面が決める）。 */
  fun observePlans(): Flow<List<PlanSummary>>

  /** 保存済みの計画。無ければ null。 */
  suspend fun loadPlan(planId: Long): PlanDetail?

  /** 下書き（[draftId] があればそれ、無ければ [planId] の計画の下書き）。無い・読めなければ null。 */
  suspend fun loadDraft(planId: Long, draftId: Long?): StoredPlanDraft?

  /** 計画の版と状態の変化（→ docs/specs/plans.md の「変更の履歴」）。計画が無ければ空。 */
  suspend fun loadHistory(planId: Long): PlanHistoryLog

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
}
