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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.R
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
import java.time.LocalDate
import kotlin.uuid.Uuid

/** 変更の履歴の一覧（計画の詳細の ⋮ から全画面で開く → docs/specs/plans.md の「履歴の一覧」）。 */
@Composable
fun PlanHistoryRoute(
  viewModel: PlanDetailViewModel,
  onBack: () -> Unit,
  onOpenVersion: (versionId: Uuid) -> Unit,
) {
  // 開くたびに読み直す（保存・状態の変化で増えるため）。
  LaunchedEffect(viewModel) { viewModel.history.load() }
  val history by viewModel.history.log.collectAsStateWithLifecycle()
  val failed by viewModel.history.failed.collectAsStateWithLifecycle()
  PlanHistoryScreen(history = history, onBack = onBack, onOpenVersion = onOpenVersion, failed = failed)
}

@Composable
internal fun PlanHistoryScreen(
  history: PlanHistoryLog?,
  onBack: () -> Unit,
  onOpenVersion: (versionId: Uuid) -> Unit,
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
 * 履歴の 1 行。左に時刻、右に何があったか。版の行は下に 1 つ前の版から変わったものを 1 行ずつ（足した緑・外した赤・変えた橙）、
 * [HISTORY_CHANGE_LIMIT] 行まで添えて押せる。残りは「▾ ほか N 件」を押すとその場で広がる。状態の変化の行は灰色の字で、押せない。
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
    (entry as? PlanHistoryEntry.Version)?.changes?.takeIf { it.isNotEmpty() }?.let { changes -> ChangeLines(entry.key, changes) }
  }
}

/** 変わったものの行。多ければ [HISTORY_CHANGE_LIMIT] 行で止め、「▾ ほか N 件」「▴ たたむ」で広げる・たたむ。 */
@Composable
private fun ChangeLines(key: String, changes: List<HistoryChangeLine>) {
  var expanded by rememberSaveable(key) { mutableStateOf(false) }
  val overflow = changes.size > HISTORY_CHANGE_LIMIT
  val shown = if (overflow && !expanded) changes.take(HISTORY_CHANGE_LIMIT) else changes
  Column(modifier = Modifier.padding(top = PathlySpacing.xxs).testTag("planHistoryChanges:$key")) {
    shown.forEach { change ->
      Text(
        text = change.text,
        style = MaterialTheme.typography.bodySmall,
        color = changeColor(change.kind),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (overflow) {
      Text(
        text = if (expanded) "▴ たたむ" else "▾ ほか ${changes.size - HISTORY_CHANGE_LIMIT}件",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clickable(onClickLabel = if (expanded) "たたむ" else "全部見る") { expanded = !expanded }
          .padding(vertical = PathlySpacing.sm)
          .testTag("planHistoryMore:$key"),
      )
    }
  }
}

@Composable
private fun changeColor(kind: HistoryChangeKind): Color = when (kind) {
  HistoryChangeKind.ADDED -> PathlyTheme.diffColors.added
  HistoryChangeKind.REMOVED -> PathlyTheme.diffColors.removed
  HistoryChangeKind.CHANGED -> PathlyTheme.diffColors.changed
}

/** 版の行に出す変わったものの数（残りは「ほか N 件」）。 */
internal const val HISTORY_CHANGE_LIMIT = 5
