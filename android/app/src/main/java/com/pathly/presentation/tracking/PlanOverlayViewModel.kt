package com.pathly.presentation.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanGroup
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanView
import com.pathly.presentation.plans.groupPlans
import com.pathly.util.Logger
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject
import kotlin.uuid.Uuid

/** レイヤーの「計画を重ねる」の 1 行。 */
data class PlanOverlayRow(
  val plan: PlanView,
  /** 自動で重なる計画（今日の計画・記録中の経路が結び付いた計画）。 */
  val isAuto: Boolean,
  val shown: Boolean,
  /** 地図に出す日（今日が日付に入る計画は今日の日）。null なら全部の日。 */
  val day: Int?,
)

/** 地図に描く計画（[items] は出す日の場所の行。番号は日ごとの番号のまま）。 */
data class PlanOverlayDrawing(
  val plan: PlanView,
  val items: List<PlanItemView>,
  val numbers: Map<Uuid, Int>,
)

/** 「ほかの計画を選ぶ」の区分と、その中の計画（[PlanOverlayChoice.shown] は今重ねているか）。 */
data class PlanOverlayChoiceSection(val group: PlanGroup, val choices: List<PlanOverlayChoice>)

data class PlanOverlayChoice(val summary: PlanSummary, val shown: Boolean)

data class PlanOverlayUiState(
  val today: LocalDate = LocalDate.now(),
  val rows: List<PlanOverlayRow> = emptyList(),
  val drawings: List<PlanOverlayDrawing> = emptyList(),
  val choices: List<PlanOverlayChoiceSection> = emptyList(),
) {
  /** 重ねている計画の数（下のシートの「計画」のタブに添える）。 */
  val shownCount: Int get() = rows.count { it.shown }
}

/**
 * 記録画面の地図に重ねる計画（→ docs/specs/plans.md の「記録画面に重ねる」・adr/0051）。今日の計画と、記録中の経路が結び付いた計画は
 * 自動で重ね、ほかの計画はレイヤーから選ぶ。選んだもの・外したものは保存せず、この ViewModel が残る間（アプリを使っている間）だけ覚える。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanOverlayViewModel @Inject constructor(
  private val planQueries: PlanQueries,
) : ViewModel() {

  private val logger = Logger("PlanOverlayViewModel")

  private val selection = MutableStateFlow(PlanOverlaySelection())

  private val _fitRequest = MutableStateFlow<List<PlanPlace>?>(null)

  /** 手で重ねた計画の場所（地図をそこへ寄せる）。寄せたら [consumeFit] で消す。 */
  val fitRequest: StateFlow<List<PlanPlace>?> = _fitRequest.asStateFlow()

  /** 端末の今日（日付が変わったら流し直す。1 分ごとに見る）。 */
  private val today: Flow<LocalDate> = flow {
    while (true) {
      emit(LocalDate.now())
      delay(TODAY_CHECK_MILLIS)
    }
  }.distinctUntilChanged()

  /** 自動で重ねる計画の id と、保存済みの計画（id → 一覧の行）。 */
  private val sources = combine(planQueries.observePlans(), planQueries.observeDatedPlans(), today) { summaries, dated, day ->
    val saved = summaries.filter { it.plan.isSaved }
    val auto = autoOverlayPlanIds(dated, saved.filter { it.isRecording }.map { it.plan }, day)
    Sources(day, saved, dated.associateBy { it.id }, auto)
  }

  private data class Sources(val today: LocalDate, val saved: List<PlanSummary>, val dated: Map<Uuid, PlanView>, val autoIds: List<Uuid>)

  /** 重ねる計画の中身（計画の一覧が変わるたびに読み直す。保存・場所の名前の変更が地図に出るように）。 */
  private val details: Flow<Pair<Sources, Map<Uuid, PlanDetail>>> = combine(sources, selection) { src, sel ->
    src to sel.shownIds(src.autoIds, src.saved.mapTo(HashSet()) { it.plan.id }, src.today)
  }.mapLatest { (src, ids) ->
    src to ids.mapNotNull { id -> load(id)?.let { id to it } }.toMap()
  }

  val uiState: StateFlow<PlanOverlayUiState> = combine(details, selection) { (src, loaded), sel ->
    val existing = src.saved.mapTo(HashSet()) { it.plan.id }
    val shown = sel.shownIds(src.autoIds, existing, src.today)

    // 一覧の行の計画は下書きの名前・日付のことがあるので、地図と行には保存した計画を使う。
    fun planOf(id: Uuid): PlanView? = loaded[id]?.plan ?: src.dated[id] ?: src.saved.firstOrNull { it.plan.id == id }?.plan
    val rowIds = (src.autoIds + sel.manualIds).distinct().filter { it in existing }
    val rows = rowIds.mapNotNull { id ->
      val plan = planOf(id) ?: return@mapNotNull null
      PlanOverlayRow(plan, isAuto = id in src.autoIds, shown = id in shown, day = overlayDayOf(plan, src.today))
    }
    val drawings = shown.mapNotNull { id ->
      val detail = loaded[id] ?: return@mapNotNull null
      val day = overlayDayOf(detail.plan, src.today)
      PlanOverlayDrawing(detail.plan, detail.items.filter { it.isPlace && (day == null || it.dayIndex == day) }, detail.placeNumbers)
    }
    val choices = groupPlans(src.saved, src.today).map { (group, plans) ->
      PlanOverlayChoiceSection(group, plans.map { PlanOverlayChoice(it, it.plan.id in shown) })
    }
    PlanOverlayUiState(src.today, rows, drawings, choices)
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlanOverlayUiState())

  init {
    // 消した計画は、手で重ねた計画から抜く。
    viewModelScope.launch {
      planQueries.observePlans().collect { plans ->
        val ids = plans.mapTo(HashSet()) { it.plan.id }
        selection.update { it.prune(ids) }
      }
    }
  }

  /** 重ねる・外す（レイヤーの行のスイッチ・「ほかの計画を選ぶ」のチェック）。手で重ねたら、その計画が入るように地図を寄せる。 */
  fun toggle(planId: Uuid, on: Boolean) {
    val state = uiState.value
    val autoIds = state.rows.filter { it.isAuto }.map { it.plan.id }
    selection.update { it.toggle(planId, on, autoIds, state.today) }
    if (on && planId !in autoIds) {
      viewModelScope.launch {
        val detail = load(planId) ?: return@launch
        val places = detail.items.mapNotNull { it.place }
        if (places.isNotEmpty()) _fitRequest.value = places
      }
    }
  }

  fun consumeFit() {
    _fitRequest.value = null
  }

  private suspend fun load(planId: Uuid): PlanDetail? = try {
    planQueries.loadPlan(planId)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logger.e("Failed to load plan $planId for the overlay", e)
    null
  }

  private companion object {
    const val TODAY_CHECK_MILLIS = 60_000L
  }
}
