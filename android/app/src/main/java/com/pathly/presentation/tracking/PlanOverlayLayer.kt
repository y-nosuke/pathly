package com.pathly.presentation.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanStatus
import com.pathly.presentation.plans.planDateSummary
import com.pathly.presentation.plans.planDayColor
import com.pathly.ui.theme.PathlySpacing
import java.time.LocalDate

// 記録画面のレイヤー［≋］の「計画を重ねる」と、「ほかの計画を選ぶ」のダイアログ（→ docs/specs/plans.md の「記録画面に重ねる」）。

/**
 * レイヤーの中の「計画を重ねる」: 自動で重なる計画と手で重ねた計画の行（スイッチで重ねる・外す）と、ほかの計画を選ぶ行。
 * 行が無いときは「計画を選んで重ねる」の 1 行だけ。
 */
@Composable
internal fun PlanOverlayLayerItems(
  rows: List<PlanOverlayRow>,
  today: LocalDate,
  onToggle: (planId: Long, on: Boolean) -> Unit,
  onChoose: () -> Unit,
) {
  if (rows.isNotEmpty()) {
    Text(
      text = "計画を重ねる",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = PathlySpacing.lg, vertical = PathlySpacing.xs),
    )
    rows.forEach { row ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .toggleable(value = row.shown, role = Role.Switch, onValueChange = { onToggle(row.plan.id, it) })
          .heightIn(min = 48.dp)
          .padding(horizontal = PathlySpacing.lg)
          .testTag("planOverlayRow:${row.plan.id}"),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        DayDot(planDayColor(row.day ?: 1))
        Spacer(modifier = Modifier.width(PathlySpacing.md))
        Column(modifier = Modifier.weight(1f)) {
          Text(text = row.plan.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            text = rowSupporting(row, today),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(modifier = Modifier.width(PathlySpacing.sm))
        // 行全体で切り替える（スイッチ単体は押せる範囲が狭い）。
        Switch(checked = row.shown, onCheckedChange = null)
      }
    }
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(role = Role.Button, onClick = onChoose)
      .heightIn(min = 48.dp)
      .padding(horizontal = PathlySpacing.lg)
      .testTag("planOverlayChoose"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(painter = painterResource(R.drawable.ic_event_note), contentDescription = null)
    Spacer(modifier = Modifier.width(PathlySpacing.md))
    Text(
      text = if (rows.isEmpty()) "計画を選んで重ねる" else "ほかの計画を選ぶ",
      style = MaterialTheme.typography.bodyLarge,
      modifier = Modifier.weight(1f),
    )
    Icon(painter = painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** 行の 2 行目: 今日の計画は「2日目・今日」「今日・日帰り」、記録中の経路が結び付いた計画は「記録中の経路と結び付き」、ほかは日付。 */
private fun rowSupporting(row: PlanOverlayRow, today: LocalDate): String = when {
  row.isAuto && row.day != null -> if (row.plan.isDayTrip) "今日・日帰り" else "${row.day}日目・今日"
  row.isAuto -> "記録中の経路と結び付き"
  else -> planDateSummary(row.plan, today)
}

/**
 * 「ほかの計画を選ぶ」: 保存済みの計画を一覧と同じ区分・並びで出し、チェックですぐ重ねる・外す。長い一覧はダイアログの中でスクロールする。
 */
@Composable
internal fun PlanOverlayPickerDialog(
  sections: List<PlanOverlayChoiceSection>,
  today: LocalDate,
  onToggle: (planId: Long, on: Boolean) -> Unit,
  onClose: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onClose,
    modifier = Modifier.testTag("planOverlayPicker"),
    title = { Text("重ねる計画") },
    text = {
      if (sections.isEmpty()) {
        Text(
          text = "計画がありません。計画のタブで作ると、ここから重ねられます。",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        LazyColumn {
          sections.forEach { section ->
            item(key = "group:${section.group.name}") {
              Text(
                text = section.group.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = PathlySpacing.sm, bottom = PathlySpacing.xxs),
              )
            }
            section.choices.forEach { choice ->
              item(key = "plan:${choice.summary.plan.id}") {
                PlanChoiceRow(choice.summary.plan, choice.shown, today, onToggle)
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onClose) { Text("閉じる") } },
  )
}

@Composable
private fun PlanChoiceRow(plan: Plan, shown: Boolean, today: LocalDate, onToggle: (planId: Long, on: Boolean) -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .toggleable(value = shown, role = Role.Checkbox, onValueChange = { onToggle(plan.id, it) })
      .testTag("planOverlayChoice:${plan.id}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(checked = shown, onCheckedChange = null)
    Spacer(modifier = Modifier.width(PathlySpacing.sm))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = plan.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(
        text = planDateSummary(plan, today) + if (plan.status == PlanStatus.CANCELLED) "・中止" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/** 日の色の点（行の頭）。 */
@Composable
private fun DayDot(color: Color) {
  Box(
    modifier = Modifier
      .size(12.dp)
      .background(color, CircleShape),
  )
}
