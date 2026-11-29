package com.pathly.presentation.plans

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.R
import com.pathly.domain.model.PlanHistoryLog
import com.pathly.ui.theme.PathlySpacing
import java.time.LocalDate

/** 変更の履歴の一覧（計画の詳細の ⋮ から全画面で開く → docs/specs/plans.md の「履歴の一覧」）。 */
@Composable
fun PlanHistoryRoute(
  viewModel: PlanDetailViewModel,
  onBack: () -> Unit,
  onOpenVersion: (versionId: Long) -> Unit,
) {
  // 開くたびに読み直す（保存・状態の変化で増えるため）。
  LaunchedEffect(viewModel) { viewModel.loadHistory() }
  val history by viewModel.history.collectAsStateWithLifecycle()
  val failed by viewModel.historyFailed.collectAsStateWithLifecycle()
  PlanHistoryScreen(history = history, onBack = onBack, onOpenVersion = onOpenVersion, failed = failed)
}

@Composable
internal fun PlanHistoryScreen(
  history: PlanHistoryLog?,
  onBack: () -> Unit,
  onOpenVersion: (versionId: Long) -> Unit,
  modifier: Modifier = Modifier,
  /** 読めなかった（一覧の代わりに知らせる）。 */
  failed: Boolean = false,
) {
  val today = remember { LocalDate.now() }
  val entries = remember(history, today) { history?.let { planHistoryEntries(it, today) } }
  Surface(modifier = modifier.fillMaxSize().testTag("planHistory"), color = MaterialTheme.colorScheme.background) {
    Column(modifier = Modifier.statusBarsPadding().navigationBarsPadding()) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
          Icon(painter = painterResource(R.drawable.ic_arrow_back), contentDescription = "戻る")
        }
        Text(text = "変更の履歴", style = MaterialTheme.typography.titleLarge, maxLines = 1)
      }
      LazyColumn(modifier = Modifier.weight(1f).testTag("planHistoryList")) {
        if (failed || (entries != null && entries.isEmpty())) {
          item(key = "empty") {
            Text(
              text = if (failed) "変更の履歴を読めませんでした" else "履歴はまだありません",
              style = MaterialTheme.typography.bodyLarge,
              textAlign = TextAlign.Center,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().padding(PathlySpacing.xxl),
            )
          }
        }
        items(entries.orEmpty(), key = { it.key }) { entry ->
          HistoryRow(
            entry = entry,
            today = today,
            onClick = (entry as? PlanHistoryEntry.Version)?.takeIf { it.readable }?.let { { onOpenVersion(it.versionId) } },
          )
          HorizontalDivider(modifier = Modifier.padding(start = PathlySpacing.screenEdge), color = MaterialTheme.colorScheme.outlineVariant)
        }
      }
    }
  }
}

/**
 * 履歴の 1 行。左に時刻、右に何があったか。版の行は下に 1 つ前の版との違いの要約（2 行まで）を添えて押せる。
 * 状態の変化の行は灰色の字で、押せない。
 */
@Composable
private fun HistoryRow(entry: PlanHistoryEntry, today: LocalDate, onClick: (() -> Unit)?) {
  val muted = entry is PlanHistoryEntry.Status || onClick == null
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .then(if (onClick != null) Modifier.clickable(onClickLabel = "この版を見る", onClick = onClick) else Modifier)
      .padding(horizontal = PathlySpacing.screenEdge, vertical = PathlySpacing.md)
      .testTag("planHistoryRow:${entry.key}"),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = historyTime(entry.at, today = today),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
      Spacer(modifier = Modifier.width(PathlySpacing.md))
      Text(
        text = if (entry is PlanHistoryEntry.Version && !entry.readable) "読めない版" else entry.title,
        style = MaterialTheme.typography.bodyLarge,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
    }
    (entry as? PlanHistoryEntry.Version)?.summary?.let {
      Text(
        text = it,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = PathlySpacing.xxs),
      )
    }
  }
}
