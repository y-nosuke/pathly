package com.pathly.presentation.tracking

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.domain.model.PlanActuals
import com.pathly.domain.model.PlanCompletion
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.repository.PlanRepository
import com.pathly.ui.theme.PathlySpacing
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
 * 記録を止めたときに聞く中身: 計画と、場所の行の数・行った数・行かなかった場所の名前（行の順・重なりなし）。
 */
data class PlanCompletePrompt(
  val planId: Long,
  val title: String,
  val placeCount: Int,
  val visitedCount: Int,
  val unvisitedNames: List<String>,
)

/**
 * 結び付いた経路の記録を止めたとき、計画を完了にするか聞く（→ docs/specs/plans.md の「記録を止めたときに聞く」）。
 * 記録を終える操作は記録画面の停止と、中断していた記録の「完了にする」だけなので、記録画面で聞けば足りる。
 */
@HiltViewModel
class PlanCompletePromptViewModel @Inject constructor(
  private val planRepository: PlanRepository,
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
        val closed = withTimeoutOrNull(FINISH_WAIT_MILLIS) {
          planRepository.observeTrackStarts().first { starts -> starts.none { it.trackId == trackId && it.isActive } }
        }
        if (closed == null) return@launch
        _prompt.value = promptFor(planId, today()) ?: return@launch
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to prepare plan complete prompt", e)
      }
    }
  }

  private suspend fun promptFor(planId: Long, today: LocalDate): PlanCompletePrompt? {
    val detail = planRepository.loadPlan(planId) ?: return null
    val linked = planRepository.observePlanTracks(planId).first().mapTo(HashSet()) { it.trackId }
    val starts = planRepository.observeTrackStarts().first()
    // ほかの結び付いた経路をまだ記録していれば、止めたのは最後の記録ではない。
    if (PlanActuals.recordingTrackId(linked, starts) != null) return null
    val visited = PlanActuals.visitedPlaceIds(linked, planRepository.observeTrackVisits().first())
    val places = detail.items.mapNotNull { it.place }
    if (!PlanCompletion.shouldAsk(detail.plan, places.map { it.placeId }, visited, today)) return null
    return PlanCompletePrompt(
      planId = planId,
      title = detail.plan.title,
      placeCount = places.size,
      visitedCount = PlanActuals.visitedItemCount(places.map { it.placeId }, visited),
      unvisitedNames = places.filter { it.placeId !in visited }.distinctBy { it.placeId }.map { it.name },
    )
  }

  /** 完了にする（手で付ける完了と同じ。「完了を取り消す」で戻せる）。 */
  fun complete() {
    val prompt = _prompt.value ?: return
    _prompt.value = null
    viewModelScope.launch {
      try {
        planRepository.setPlanStatus(prompt.planId, PlanStatus.DONE)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Failed to complete plan", e)
      }
    }
  }

  /** まだ続ける（この回は聞かない。最後の日が過ぎれば自動で完了になる）。 */
  fun dismiss() {
    _prompt.value = null
  }

  private companion object {
    /** 確定を待つ長さ（長い記録は確定に時間がかかる）。過ぎたら聞かない。 */
    const val FINISH_WAIT_MILLIS = 5 * 60_000L
  }
}

/** 行かなかった場所の名前を、この数まで並べる（残りは「ほか N 件」）。 */
internal const val UNVISITED_NAME_LIMIT = 5

/** 「「鎌倉散歩」を完了にしますか？」。外を押して閉じたときは「まだ続ける」と同じ。 */
@Composable
internal fun PlanCompletePromptDialog(prompt: PlanCompletePrompt, onComplete: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    modifier = Modifier.testTag("planCompletePrompt"),
    title = { Text("「${prompt.title}」を完了にしますか？", maxLines = 2, overflow = TextOverflow.Ellipsis) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PathlySpacing.xs)) {
        completeSummaryLines(prompt).forEach { line ->
          Text(text = line, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
          text = "後から計画の詳細でも変えられます。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    confirmButton = {
      TextButton(onClick = onComplete, modifier = Modifier.testTag("planCompletePromptDone")) { Text("完了にする") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.testTag("planCompletePromptKeep")) { Text("まだ続ける") }
    },
  )
}

/** ダイアログの本文の行（「行った 6/8」「行かなかった場所:」「・報国寺」…「ほか 2 件」）。場所の行が無ければ空。 */
internal fun completeSummaryLines(prompt: PlanCompletePrompt): List<String> = when {
  prompt.placeCount == 0 -> emptyList()

  prompt.unvisitedNames.isEmpty() -> listOf("計画した場所にすべて行きました（${prompt.visitedCount}/${prompt.placeCount}）")

  else -> buildList {
    add("行った ${prompt.visitedCount}/${prompt.placeCount}")
    add("行かなかった場所:")
    prompt.unvisitedNames.take(UNVISITED_NAME_LIMIT).forEach { add("・$it") }
    val rest = prompt.unvisitedNames.size - UNVISITED_NAME_LIMIT
    if (rest > 0) add("ほか $rest 件")
  }
}
