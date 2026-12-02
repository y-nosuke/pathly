package com.pathly.presentation.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.ui.theme.PathlySpacing

/** 行かなかった場所の名前を、この数まで並べる（残りは「ほか N 件」）。 */
internal const val UNVISITED_NAME_LIMIT = 5

/**
 * 「「鎌倉散歩」を完了にしますか？」（→ docs/specs/plans.md の「完了にするか聞く」）。記録を止めたとき・計画の詳細で保存したときに出す。
 * 「もう聞かない」にチェックを付けて答えると、この計画では以後聞かない（付けなければ、また条件に当たったときに聞く）。
 * 外を押して閉じたときは「まだ続ける」と同じ。
 *
 * @param onAnswer 完了にするか（［完了にする］で true）と、もう聞かないか。
 */
@Composable
internal fun PlanCompleteDialog(prompt: PlanCompletePrompt, onAnswer: (complete: Boolean, stopAsking: Boolean) -> Unit) {
  var stopAsking by rememberSaveable(prompt.planId) { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = { onAnswer(false, stopAsking) },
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
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = stopAsking, role = Role.Checkbox, onValueChange = { stopAsking = it })
            .testTag("planCompletePromptStopAsking"),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(checked = stopAsking, onCheckedChange = null)
          Text(text = "この計画ではもう聞かない", style = MaterialTheme.typography.bodyMedium)
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { onAnswer(true, stopAsking) }, modifier = Modifier.testTag("planCompletePromptDone")) { Text("完了にする") }
    },
    dismissButton = {
      TextButton(onClick = { onAnswer(false, stopAsking) }, modifier = Modifier.testTag("planCompletePromptKeep")) { Text("まだ続ける") }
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
