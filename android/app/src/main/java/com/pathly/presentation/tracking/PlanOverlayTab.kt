package com.pathly.presentation.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanView
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.plans.planDateSummary
import com.pathly.presentation.plans.planDayColor
import com.pathly.ui.theme.PathlySpacing
import java.time.LocalDate
import kotlin.uuid.Uuid

// 記録画面の下のシートの「計画」のタブ（→ docs/specs/plans.md の「記録画面に重ねる」・adr/0057）。

/**
 * 「計画」のタブの中身: 先頭に自動で重なる計画（今日の計画・記録中の経路が結び付いた計画）、その下にほかの保存済みの計画を
 * 計画の一覧と同じ区分・並びで出す。行のチェックですぐ重ねる・外す（手で重ねたら、その計画が入るように地図を寄せる → ViewModel）。
 */
@Composable
internal fun ColumnScope.PlanOverlayTabContent(
  rows: List<PlanOverlayRow>,
  sections: List<PlanOverlayChoiceSection>,
  today: LocalDate,
  onToggle: (planId: Uuid, on: Boolean) -> Unit,
) {
  SheetHeader(title = "重ねる計画", subtitle = "地図に重ねる計画を選ぶ（${rows.count { it.shown }}件）")
  val autoRows = rows.filter { it.isAuto }
  val autoIds = autoRows.mapTo(HashSet()) { it.plan.id }
  // 先頭に出した計画は、下の区分には二度出さない。
  val rest = sections
    .map { section -> section.copy(choices = section.choices.filter { it.summary.plan.id !in autoIds }) }
    .filter { it.choices.isNotEmpty() }
  if (autoRows.isEmpty() && rest.isEmpty()) {
    Text(
      text = "計画がありません。計画のタブで作ると、ここから重ねられます。",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = SheetContentHorizontalPadding, vertical = PathlySpacing.sm),
    )
    return
  }
  LazyColumn(
    modifier = Modifier
      .weight(1f, fill = false)
      .testTag("planOverlayList"),
  ) {
    if (autoRows.isNotEmpty()) {
      item(key = "group:auto") { SectionLabel("今日・結び付き") }
      autoRows.forEach { row ->
        item(key = "plan:${row.plan.id}") {
          PlanChoiceRow(
            plan = row.plan,
            supporting = autoRowSupporting(row),
            shown = row.shown,
            dotColor = planDayColor(row.day ?: 1),
            onToggle = onToggle,
          )
        }
      }
    }
    rest.forEach { section ->
      item(key = "group:${section.group.name}") { SectionLabel(section.group.label) }
      section.choices.forEach { choice ->
        val plan = choice.summary.plan
        item(key = "plan:${plan.id}") {
          PlanChoiceRow(
            plan = plan,
            supporting = planDateSummary(plan, today) + if (plan.status == PlanStatus.CANCELLED) "${LIST_SEPARATOR}中止" else "",
            shown = choice.shown,
            // 手で重ねた計画は全部の日を日ごとの色で出す。行の印は 1 日目の色。
            dotColor = planDayColor(1),
            onToggle = onToggle,
          )
        }
      }
    }
  }
}

/** 自動で重なる計画の行の 2 行目: 今日の計画は「2日目 ・ 今日」「今日 ・ 日帰り」、記録中の経路が結び付いた計画は「記録中の経路と結び付き」。 */
private fun autoRowSupporting(row: PlanOverlayRow): String = when {
  row.day != null -> if (row.plan.isDayTrip) "今日${LIST_SEPARATOR}日帰り" else "${row.day}日目${LIST_SEPARATOR}今日"
  else -> "記録中の経路と結び付き"
}

@Composable
private fun SectionLabel(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = SheetContentHorizontalPadding, end = SheetContentHorizontalPadding, top = PathlySpacing.sm, bottom = PathlySpacing.xxs),
  )
}

@Composable
private fun PlanChoiceRow(
  plan: PlanView,
  supporting: String,
  shown: Boolean,
  dotColor: Color,
  onToggle: (planId: Uuid, on: Boolean) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .toggleable(value = shown, role = Role.Checkbox, onValueChange = { onToggle(plan.id, it) })
      .heightIn(min = 56.dp)
      // チェックボックスは押せる範囲の分だけ内側に余白を持つので、その分を引いて字の左端を 20dp 付近にそろえる。
      .padding(start = PathlySpacing.sm, end = SheetContentHorizontalPadding)
      .testTag("planOverlayChoice:${plan.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
  ) {
    // 行全体で切り替える（チェックボックス単体は押せる範囲が狭い）。
    Checkbox(checked = shown, onCheckedChange = null, modifier = Modifier.padding(PathlySpacing.md))
    // 地図の番号と対応が分かるよう、重ねている計画には日の色の印を出す。
    Box(
      modifier = Modifier
        .size(12.dp)
        .background(if (shown) dotColor else Color.Transparent, CircleShape),
    )
    Column(modifier = Modifier.weight(1f).padding(start = PathlySpacing.xs)) {
      Text(text = plan.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(
        text = supporting,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
