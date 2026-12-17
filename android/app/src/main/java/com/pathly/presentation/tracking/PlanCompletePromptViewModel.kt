package com.pathly.presentation.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.data.tracking.TrackingController
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.shared.TrackId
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
import javax.inject.Inject
import kotlin.uuid.Uuid

/**
 * 結び付いた経路の記録を止めたとき、計画を完了にするか聞く（→ docs/specs/plans.md の「完了にするか聞く」）。
 * 記録を終える操作は記録画面の停止と、中断していた記録の「完了にする」だけなので、記録画面で聞けば足りる。
 */
@HiltViewModel
class PlanCompletePromptViewModel @Inject constructor(
  private val trackingController: TrackingController,
  private val completion: PlanCompletionUseCase,
) : ViewModel() {

  private val logger = Logger("PlanCompletePrompt")

  private val _prompt = MutableStateFlow<PlanCompletePrompt?>(null)
  val prompt: StateFlow<PlanCompletePrompt?> = _prompt.asStateFlow()

  /**
   * 記録サービスで [trackId] の記録を止めた。記録を終える操作の結果（確定して経路を閉じた後に返る）を待ち、
   * 結び付いた計画が聞く条件に当たっていれば聞く（完了は自動では付かないので、最後の日の後に止めても聞く → adr/0060）。
   */
  fun onTrackingStopped(trackId: Uuid) {
    viewModelScope.launch {
      try {
        val finished = withTimeoutOrNull(FINISH_WAIT_MILLIS) {
          trackingController.finishedRecordings.first { it.trackId == TrackId(trackId) }
        } ?: return@launch
        show(finished.planCompletePrompt)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to prepare plan complete prompt", e)
      }
    }
  }

  /** 記録を終える操作が返した中身で聞く（中断していた記録を「完了にする」とき）。null なら聞かない。 */
  fun show(prompt: PlanCompletePrompt?) {
    _prompt.value = prompt ?: return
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
