package com.pathly.presentation.plans

import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.sameContentAs
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.uuid.Uuid

/**
 * ほかの画面での変化を、計画の詳細の編集中の中身に合わせる（→ docs/specs/plans.md の「計画で使っている場所」・「保存と下書き」）。
 *
 * - 場所を消した・まとめた・名前が変わった: 行をその場で合わせる（[keepInStep]）。
 * - 同じ計画の詳細をほかで開いて変えた（計画 → 場所詳細 → 同じ計画、と開ける）: 戻ったときに、書いてあるもので読み直す（[shown]）。
 *   読み直さないと、この画面の古い中身で、後から変えた下書きを上書きしてしまう。
 */
internal class PlanOutsideChanges(
  private val scope: CoroutineScope,
  private val planQueries: PlanQueries,
  private val logger: Logger,
  private val places: Flow<Map<Uuid, PlanPlace>>,
  private val state: StateFlow<PlanDetailState>,
  /** 編集中の状態を書き換える（操作には数えない）。 */
  private val update: ((PlanEditState) -> PlanEditState) -> Unit,
  /** 読み直した状態と、その下書きの id を入れる。 */
  private val replace: (PlanDetailState, draftId: Uuid?) -> Unit,
  /** 場所を消した・まとめたのに合わせて行が変わったことを、一言出す。 */
  private val tellOutsideChange: () -> Unit,
) {
  // 画面が隠れている（戻って読み直しが終わるまで）。
  private var hidden = false

  // 隠れたときの、計画を保存した時刻（ほかで保存されたかを見る）。
  private var savedAtWhenHidden: Date? = null

  // 隠れたときの下書きを書けなかった。変更はこの画面にしか無いので、読み直さない。
  private var hiddenWriteFailed = false

  // 隠れている間に、場所を消した・まとめたのに合わせて行が変わった。
  private var outsideChanged = false

  private fun edit(): PlanEditState? = (state.value as? PlanDetailState.Loaded)?.edit

  fun keepInStep() {
    keepPlacesFresh()
    keepInStepWithSaved()
  }

  /**
   * 行が持つ場所の名前・座標を、場所の一覧の今の値に合わせる（場所の名前は場所のもの → docs/specs/plans.md）。
   * 施設を登録すると、名前は Google から引いた後で入るので、足した直後の行は名前が無く緯度経度で出てしまう。
   * 場所が消えたら、それを指す保存していない行を外す（→ docs/specs/plans.md の「計画で使っている場所」）。
   */
  private fun keepPlacesFresh() {
    scope.launch {
      var previous = emptySet<Uuid>()
      places.collect { known ->
        val gone = previous - known.keys
        previous = known.keys
        applyOutsideChange { it.withPlacesGone(gone).withFreshPlaces(known) }
      }
    }
  }

  /**
   * 保存済みの計画がほかの画面で変わったら（場所を消した・まとめた・その取り消し）、編集中の中身に合わせる
   * （→ docs/specs/plans.md の「計画で使っている場所」）。新しい計画は保存してから見張る。
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  private fun keepInStepWithSaved() {
    scope.launch {
      state.map { (it as? PlanDetailState.Loaded)?.edit?.saved?.plan?.id }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) emptyFlow() else planQueries.observePlanDetail(id) }
        .collect { after -> if (after != null) applyOutsideChange { it.withSavedChanged(after) } }
    }
  }

  /**
   * ほかの画面での変化を編集中の状態に当てる（操作には数えない）。手を付けている（保存していない変更・下書き・新しい計画）ときに
   * 中身が変わったら、黙って行が消えたように見えないよう一言出す。変わるのはほかの画面にいる間なので、画面の合図（events）ではなく
   * 戻ったときに出す一言（ViewModel の returnMessage）にする（画面が裏にある間は合図を受ける人がいない）。
   */
  private fun applyOutsideChange(transform: (PlanEditState) -> PlanEditState) {
    val before = edit() ?: return
    update(transform)
    val after = edit() ?: return
    if ((before.hasEditsToReplace || before.isNew) && !after.detail.sameContentAs(before.detail)) {
      outsideChanged()
    }
  }

  fun hidden() {
    hidden = true
    hiddenWriteFailed = false
    savedAtWhenHidden = edit()?.saved?.plan?.updatedAt
  }

  fun hiddenWriteFailed() {
    hiddenWriteFailed = true
  }

  /** 行が変わった一言を出す。隠れている間は控えるだけにし、戻ったときに決める（中身を読み直すなら、合わせた行は無くなるので出さない）。 */
  private fun outsideChanged() {
    if (hidden) outsideChanged = true else tellOutsideChange()
  }

  /** 画面がまた見えた。隠れたときの下書きを書き終えてから呼ぶ。 */
  suspend fun shown() {
    if (!hidden) return
    try {
      reloadIfChangedElsewhere()
    } finally {
      hidden = false
      if (outsideChanged) tellOutsideChange()
      outsideChanged = false
    }
  }

  /** 隠れるときに変更は下書きに残しているので、下書きが自分の書いたもの（番号と時刻が同じ）でなければ、ほかで変わっている。 */
  private suspend fun reloadIfChangedElsewhere() {
    val e = edit() ?: return
    if (hiddenWriteFailed || e.isSaving) return
    val planId = e.saved?.plan?.id ?: Uuid.NIL
    val draft = if (planId != Uuid.NIL || e.draftId != null) planQueries.loadDraft(planId, e.draftId) else null
    val saved = if (planId != Uuid.NIL) planQueries.loadPlan(planId) else null
    val planGone = planId != Uuid.NIL && saved == null
    // 計画の更新時刻は保存したときだけ進む（場所を消した・まとめたのは行が変わるだけで、編集中の中身に合わせてある）。
    // ほかで保存していたら、一つ戻す・進めるの控えに前の名前・日付が残るので、読み直す。
    val savedElsewhere = saved != null && saved.plan.updatedAt != savedAtWhenHidden
    if (!planGone && !savedElsewhere && draft?.draftId == e.draftId && draft?.updatedAt == e.draftUpdatedAt) return
    outsideChanged = false
    val reloaded = when {
      planGone -> PlanDetailState.Missing
      draft != null -> PlanDetailState.Loaded(PlanEditState.ofDraft(draft, saved))
      saved != null -> PlanDetailState.Loaded(PlanEditState.ofSaved(saved))
      else -> PlanDetailState.Missing
    }
    replace(reloaded, draft?.draftId)
  }

  /**
   * 書いた下書き [draftId] の時刻（ほかで書き換わったかを、この時刻で見分ける）。引けなくても、書けたことには変わりないので
   * 失敗にしない（戻ったときに読み直すだけ）。
   */
  suspend fun writtenAt(planId: Uuid, draftId: Uuid): Date = try {
    planQueries.loadDraft(planId, draftId)?.updatedAt
  } catch (failure: CancellationException) {
    throw failure
  } catch (failure: Exception) {
    logger.e("Plan operation failed: draft time", failure)
    null
  } ?: Date()
}
