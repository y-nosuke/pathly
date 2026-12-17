package com.pathly.presentation.plans

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanActuals
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.query.PlanCompletion
import com.pathly.domain.query.PlanCompletionCheck
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanView
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 計画の詳細の「計画の状態」（→ docs/specs/plans.md の「計画の状態」「手で完了・中止にする」「完了にするか聞く」「計画の日付の重なり」）。
 * 手で完了・中止にする・取り消す、詳細の上の帯、保存の後の「完了にしますか？」、ほかの計画との日付の重なりを受け持つ。
 *
 * 編集中の中身（[state]）は読むだけで、書き換えない。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PlanStatusActions(
  private val scope: CoroutineScope,
  private val planQueries: PlanQueries,
  private val planEdit: PlanEditUseCase,
  private val completion: PlanCompletionUseCase,
  private val state: StateFlow<PlanDetailState>,
  private val onFailed: (String) -> Unit,
) {
  private val logger = Logger("PlanStatusActions")

  private val edit: PlanEditState? get() = (state.value as? PlanDetailState.Loaded)?.edit

  private val savedDetail = state.map { (it as? PlanDetailState.Loaded)?.edit?.saved }

  /** 日付のある保存済みの計画（日付の重なりを見るため。中止の計画は関係しない → docs/specs/plans.md の「計画の日付の重なり」）。 */
  private val datedPlans: StateFlow<List<PlanView>> = planQueries.observeDatedPlans()
    .map { plans -> plans.filter { it.status != PlanStatus.CANCELLED } }
    .stateIn(scope, SharingStarted.Eagerly, emptyList())

  /**
   * 保存済みの計画の今の状態。結び付け・完了・中止で変わるので、保存済みの中身とは別に DB から見続ける。
   * 一度も保存していない計画は null。
   */
  val savedPlan: StateFlow<PlanView?> = savedDetail.map { it?.plan?.id ?: Uuid.NIL }
    .distinctUntilChanged()
    .flatMapLatest { id -> if (id == Uuid.NIL) flowOf(null) else planQueries.observePlan(id) }
    .stateIn(scope, SharingStarted.Eagerly, null)

  /**
   * 詳細の上の帯に出す、当たっている完了の条件の一言（→ docs/specs/plans.md の「完了にするか聞く」）。
   * 保存済みの中身と結び付きで見る（編集中の予定は入れない）。完了の候補でない・どれにも当たらなければ null。
   * 「もう聞かない」にした計画にも出す（割り込まないので）。
   */
  val completionBanner: StateFlow<String?> = combine(
    savedPlan,
    savedDetail.map { it?.items }.distinctUntilChanged(),
    savedPlan.map { it?.id ?: Uuid.NIL }.distinctUntilChanged().flatMapLatest { id ->
      if (id == Uuid.NIL) flowOf(emptySet()) else planQueries.observePlanTracks(id).map { links -> links.mapTo(HashSet()) { it.trackId } }
    },
    planQueries.observeTrackStarts(),
    planQueries.observeTrackVisits(),
  ) { plan, items, linked, starts, visits ->
    if (plan == null || items == null) null else PlanCompletion.check(PlanDetail(plan, items), linked, starts, visits, LocalDate.now())?.message
  }.stateIn(scope, SharingStarted.Eagerly, null)

  /** 手で完了・中止にする（保存を待たず、すぐ入る。確認もスナックバーも出さない）。 */
  fun setStatus(status: PlanStatus) {
    val planId = edit?.saved?.plan?.id ?: return
    scope.launchPlanOperation(logger, "状態を変えられませんでした", onFailed) { planEdit.setStatus(planId, status) }
  }

  /** 手で付けた完了・中止を取り消す。中止を取り消すと日付が重なるときは取り消さない（画面は押せなくしている）。 */
  fun undoStatus() {
    val plan = savedPlan.value ?: return
    if (plan.status == PlanStatus.CANCELLED && cancelUndoOverlap() != null) return
    scope.launchPlanOperation(logger, "取り消せませんでした", onFailed) { planEdit.undoStatus(plan.id) }
  }

  /** 中止を取り消すと日付が重なるほかの計画（無ければ null。保存済みの日付で見る）。 */
  fun cancelUndoOverlap(): PlanView? {
    val plan = savedPlan.value?.takeIf { it.status == PlanStatus.CANCELLED } ?: return null
    return PlanActuals.overlappingPlan(plan, datedPlans.value)
  }

  /** 編集中の計画を [startDate] と [dayCount] にしたとき、日が重なるほかの保存済みの計画（無ければ null）。 */
  fun overlappingPlan(startDate: LocalDate?, dayCount: Int): PlanView? {
    val plan = edit?.detail?.plan ?: return null
    return PlanActuals.overlappingPlan(plan.copy(startDate = startDate, dayCount = dayCount), datedPlans.value)
  }

  private val _completionPrompt = MutableStateFlow<PlanCompletePrompt?>(null)

  /** 保存で完了の条件に新しく当たったときの「完了にしますか？」（無ければ null）。 */
  val completionPrompt: StateFlow<PlanCompletePrompt?> = _completionPrompt.asStateFlow()

  /** 保存の前の完了の条件（保存の後と比べて、新しく当たったものがあれば聞く）。 */
  suspend fun checkBeforeSave(planId: Uuid, today: LocalDate): PlanCompletionCheck? = completion.before(planId, today)

  /** 保存の後に条件を一つずつ比べ、この保存で新しく当たったものがあれば聞く（「もう聞かない」にした計画は聞かない）。 */
  suspend fun askAfterSave(planId: Uuid, before: PlanCompletionCheck?, today: LocalDate) {
    _completionPrompt.value = completion.checkOnSave(planId, before, today)
  }

  /** 「完了にしますか？」に答えた（［完了にする］なら [complete]。「もう聞かない」に付けていたら [stopAsking]）。 */
  fun answerCompletion(complete: Boolean, stopAsking: Boolean) {
    val prompt = _completionPrompt.value ?: return
    _completionPrompt.value = null
    if (!complete && !stopAsking) return
    scope.launchPlanOperation(logger, "状態を変えられませんでした", onFailed) { completion.answer(prompt.planId, complete, stopAsking) }
  }
}
