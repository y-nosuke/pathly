package com.pathly.presentation.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.repository.PlanRepository
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.util.Logger
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import javax.inject.Inject

/**
 * 結び付いた経路の記録を止めたとき、計画を完了にするか聞く（→ docs/specs/plans.md の「完了にするか聞く」）。
 * 記録を終える操作は記録画面の停止と、中断していた記録の「完了にする」だけなので、記録画面で聞けば足りる。
 */
@HiltViewModel
class PlanCompletePromptViewModel @Inject constructor(
  private val planRepository: PlanRepository,
  private val completion: PlanCompletionUseCase,
) : ViewModel() {

  private val logger = Logger("PlanCompletePrompt")

  private val _prompt = MutableStateFlow<PlanCompletePrompt?>(null)
  val prompt: StateFlow<PlanCompletePrompt?> = _prompt.asStateFlow()

  /**
   * [trackId] の記録を止めた。確定（立ち寄りの検出）を終えて経路が閉じるのを待ち、結び付いた計画が聞く条件に当たれば聞く
   * （閉じたときに計画の状態も求め直されるので、最後の日の後に止めて自動で完了になった計画は聞かない）。
   */
  fun onTrackingStopped(trackId: Long, today: () -> LocalDate = LocalDate::now) {
    viewModelScope.launch {
      try {
        val planId = planRepository.observeTrackPlans().first()[trackId]?.first ?: return@launch
        withTimeoutOrNull(FINISH_WAIT_MILLIS) {
          planRepository.observeTrackStarts().first { starts -> starts.none { it.trackId == trackId && it.isActive } }
        } ?: return@launch
        _prompt.value = completion.check(planId, today()) ?: return@launch
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to prepare plan complete prompt", e)
      }
    }
  }

  /** 答えた（［完了にする］なら [complete]。「もう聞かない」に付けていたら [stopAsking]）。 */
  fun answer(complete: Boolean, stopAsking: Boolean) {
    val prompt = _prompt.value ?: return
    _prompt.value = null
    if (!complete && !stopAsking) return
    viewModelScope.launch {
      try {
        completion.answer(prompt.planId, complete, stopAsking)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to answer plan complete prompt", e)
      }
    }
  }

  private companion object {
    /** 確定を待つ長さ（長い記録は確定に時間がかかる）。過ぎたら聞かない。 */
    const val FINISH_WAIT_MILLIS = 5 * 60_000L
  }
}
