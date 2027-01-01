package com.pathly.presentation.plans

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.util.Logger
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.uuid.Uuid

/** 計画の詳細を離れたときに、戻った先で出す一言（[seq] は出すたびに増える。同じ名前で続けても出し直せるように）。 */
sealed interface PlanLeaveNotice {
  val title: String
  val seq: Long

  /** 計画を消した（「取り消す」で [undoToken] を戻す）。 */
  data class Deleted(override val title: String, override val seq: Long, val undoToken: UndoToken) : PlanLeaveNotice

  /** 戻るときに変えた中身を下書きに残した（「変更を捨てる」で [draftId] を [before] に戻す。null なら下書きを消す）。 */
  data class DraftKept(override val title: String, override val seq: Long, val draftId: Uuid, val planId: Uuid?, val before: PlanEditSnapshot?) : PlanLeaveNotice
}

/**
 * 計画の詳細を離れたときの一言: 消した計画の「取り消す」と、戻るときに残した下書きの「変更を捨てる」
 * （→ docs/specs/plans.md の「保存と下書き」）。詳細は戻ると画面を離れ、戻り先は計画の一覧のことも記録画面のこともある
 * （記録画面に重ねた計画の吹き出しから開いたとき）ので、スナックバーは画面ではなくアプリ全体の器（PathlyNavHost）が出す
 * （経路の削除と同じ）。消すのはすぐで、直前の 1 件だけ [PlanEditUseCase.undoDeletePlan] で戻せる（もっと新しい控えがあれば何もしない）。
 */
@HiltViewModel
class PlanLeaveNoticeViewModel @Inject constructor(
  private val planEdit: PlanEditUseCase,
) : ViewModel() {

  private val logger = Logger("PlanLeaveNoticeViewModel")

  /** 出す一言（出し終えたら [shown] で消す）。 */
  private val _notice = MutableStateFlow<PlanLeaveNotice?>(null)
  val notice: StateFlow<PlanLeaveNotice?> = _notice.asStateFlow()

  private var count = 0L

  /** 詳細で計画を消した。 */
  fun deleted(title: String, undoToken: UndoToken) {
    _notice.value = PlanLeaveNotice.Deleted(title, ++count, undoToken)
  }

  /** 詳細で戻るときに、変えた中身を下書きに残した。 */
  fun draftKept(kept: PlanDetailEvent.DraftKept) {
    _notice.value = PlanLeaveNotice.DraftKept(kept.title, ++count, kept.draftId, kept.planId, kept.before)
  }

  /**
   * 計画の詳細を開いた。下書きの「変更を捨てる」は引っ込める（開いた詳細が同じ下書きを編集しているところを消さないように。
   * 一言を消すと、出しているスナックバーも閉じる）。消した計画の「取り消す」はそのまま。
   */
  fun detailOpened() {
    if (_notice.value is PlanLeaveNotice.DraftKept) _notice.value = null
  }

  fun shown(notice: PlanLeaveNotice) {
    if (_notice.value == notice) _notice.value = null
  }

  /** 一言のボタン（取り消す・変更を捨てる）を押した。 */
  fun act(notice: PlanLeaveNotice) {
    viewModelScope.launch {
      try {
        when (notice) {
          is PlanLeaveNotice.Deleted -> if (!planEdit.undoDeletePlan(notice.undoToken)) logger.w("Plan deletion was not undone")

          // 今回変えた分だけを捨てる。前から下書きがあればその中身に戻し、無ければ下書きを消す
          // （保存済みの中身に戻る。何も残していなかった新しい計画は、計画ごと無くなる）。
          is PlanLeaveNotice.DraftKept -> notice.before.let { before ->
            if (before == null) {
              planEdit.deleteDraft(notice.draftId)
            } else {
              planEdit.saveDraft(notice.draftId, notice.planId, before.content, before.unlinkTrackIds, before.linkTrackIds)
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to act on plan leave notice", e)
      }
    }
  }
}

/** 計画の詳細を離れたときの一言（取り消す・変更を捨てる付きのスナックバー）を出す。アプリ全体の器（PathlyNavHost の Scaffold）に 1 つだけ置く。 */
@Composable
fun PlanLeaveNoticeSnackbarEffect(viewModel: PlanLeaveNoticeViewModel, snackbarHostState: SnackbarHostState) {
  val notice by viewModel.notice.collectAsStateWithLifecycle()
  val current = notice ?: return
  LaunchedEffect(current) {
    val result = when (current) {
      is PlanLeaveNotice.Deleted -> snackbarHostState.showSnackbar(
        message = "「${current.title}」を削除しました",
        actionLabel = "取り消す",
        duration = SnackbarDuration.Short,
      )

      is PlanLeaveNotice.DraftKept -> snackbarHostState.showSnackbar(
        message = "「${current.title}」の変更を下書きに残しました",
        actionLabel = "変更を捨てる",
        duration = SnackbarDuration.Short,
      )
    }
    if (result == SnackbarResult.ActionPerformed) viewModel.act(current)
    viewModel.shown(current)
  }
}
