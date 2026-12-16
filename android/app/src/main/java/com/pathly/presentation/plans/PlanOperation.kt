package com.pathly.presentation.plans

import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 計画の詳細の操作を [CoroutineScope] で走らせる。失敗したら [failure] をログに残し、[onFailed] で画面に知らせる
 * （ViewModel と、その部品のホルダーで共通）。取り消しはそのまま投げ直す。
 */
internal fun CoroutineScope.launchPlanOperation(logger: Logger, failure: String, onFailed: (String) -> Unit, block: suspend () -> Unit) {
  launch {
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      logger.e("Plan operation failed: $failure", e)
      onFailed(failure)
    }
  }
}
