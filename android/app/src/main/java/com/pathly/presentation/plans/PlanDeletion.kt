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

/**
 * 計画の詳細で消した計画の「取り消す」。詳細は消すと画面を戻り、戻り先は計画の一覧のことも記録画面のこともある
 * （記録画面に重ねた計画の吹き出しから開いたとき）ので、スナックバーは画面ではなくアプリ全体の器（PathlyNavHost）が出す
 * （経路の削除と同じ）。消すのはすぐで、直前の 1 件だけ [PlanEditUseCase.undoDeletePlan] で戻せる（もっと新しい控えがあれば何もしない）。
 */
@HiltViewModel
class PlanDeletionViewModel @Inject constructor(
  private val planEdit: PlanEditUseCase,
) : ViewModel() {

  private val logger = Logger("PlanDeletionViewModel")

  /** 取り消しを出す削除（出し終えたら [shown] で消す）。 */
  private val _deleted = MutableStateFlow<DeletedPlan?>(null)
  val deleted: StateFlow<DeletedPlan?> = _deleted.asStateFlow()

  /** 詳細で計画を消した。同じ名前の計画を続けて消しても出し直せるよう、消すたびに別のものにする。 */
  fun deleted(title: String, undoToken: UndoToken) {
    _deleted.value = DeletedPlan(title, ++count, undoToken)
  }

  fun shown(deleted: DeletedPlan) {
    if (_deleted.value == deleted) _deleted.value = null
  }

  private var count = 0L

  fun undo(deleted: DeletedPlan) {
    viewModelScope.launch {
      try {
        if (!planEdit.undoDeletePlan(deleted.undoToken)) logger.w("Plan deletion was not undone")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to undo plan deletion", e)
      }
    }
  }
}

/** 計画を消したら「取り消す」付きのスナックバーを出す。アプリ全体の器（PathlyNavHost の Scaffold）に 1 つだけ置く。 */
@Composable
fun PlanDeletionSnackbarEffect(viewModel: PlanDeletionViewModel, snackbarHostState: SnackbarHostState) {
  val deleted by viewModel.deleted.collectAsStateWithLifecycle()
  val current = deleted ?: return
  LaunchedEffect(current) {
    val result = snackbarHostState.showSnackbar(
      message = "「${current.title}」を削除しました",
      actionLabel = "取り消す",
      duration = SnackbarDuration.Short,
    )
    if (result == SnackbarResult.ActionPerformed) viewModel.undo(current)
    viewModel.shown(current)
  }
}

/** 消した計画の名前（[seq] は消すたびに増える）と、取り消しの控えの番号。 */
data class DeletedPlan(val title: String, val seq: Long, val undoToken: UndoToken)
