package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.usecase.WishVisit
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.uuid.Uuid

/**
 * 場所の編集の「行った」（→ docs/specs/places.md の「行ったで終える」・adr/0064・adr/0082）。
 * その場所の立ち寄り（[visits]。新しい順）から選ぶか、記録なしで行った日を選ぶ・分からないことにする。
 * 記録なしの日は今日以前ならいつでも（行きたいに入れた日より前も）。ほかの回の履歴がもう指している立ち寄り（[usedStopIds]）は
 * 出すが押せない（同じ訪問を 2 回に数えない）。［決める］では溜めるだけで、入るのは場所の編集の「保存」で。
 */
@Composable
internal fun WishVisitDialog(
  visits: List<PlaceVisit>,
  usedStopIds: Set<Uuid>,
  onDecide: (WishVisit) -> Unit,
  onDismiss: () -> Unit,
  today: LocalDate = LocalDate.now(),
) {
  // 初めは、押せる立ち寄りのうちいちばん新しいもの（無ければ記録なしの行った日）を選んでおく。
  var stopId by rememberSaveable { mutableStateOf(visits.firstOrNull { it.stopId !in usedStopIds }?.stopId?.toString()) }
  var dated by rememberSaveable { mutableStateOf(true) }
  var epochDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
  var pickerOpen by rememberSaveable { mutableStateOf(false) }
  val day = LocalDate.ofEpochDay(epochDay)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("行った") },
    text = {
      // 横向き・大きい文字でも「記録なしで」まで届くように、全体も送れるようにする。
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(
          text = "行きたいから外し、「行きたいで行った」に 1 回として残します。旗を外す（行かずにやめた）のとは違い、回数に入ります。",
          style = MaterialTheme.typography.bodyMedium,
        )
        if (visits.isNotEmpty()) {
          SectionLabel("記録した立ち寄りから")
          // 立ち寄りが多いときは、この枠の中で送る。
          LazyColumn(modifier = Modifier.heightIn(max = 240.dp).testTag("wishVisitStops")) {
            items(visits, key = { it.stopId }) { visit ->
              val used = visit.stopId in usedStopIds
              ChoiceRow(
                text = wishVisitStopLabel(visit, today),
                selected = stopId == visit.stopId.toString(),
                onClick = { stopId = visit.stopId.toString() },
                tag = "wishVisitStop_${visit.stopId}",
                enabled = !used,
                note = if (used) "行きたいで行った済" else null,
              )
            }
          }
          SectionLabel("記録なしで")
        }
        ChoiceRow(
          text = "行った日",
          selected = stopId == null && dated,
          onClick = {
            stopId = null
            dated = true
          },
          tag = "unrecordedVisitDated",
        )
        if (stopId == null && dated) {
          OutlinedButton(
            onClick = { pickerOpen = true },
            modifier = Modifier
              .padding(start = PathlySpacing.xl)
              .testTag("unrecordedVisitDate"),
          ) { Text(DateFormatters.shortDate(day, today)) }
        }
        ChoiceRow(
          text = "日付は分からない",
          selected = stopId == null && !dated,
          onClick = {
            stopId = null
            dated = false
          },
          tag = "unrecordedVisitUndated",
        )
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          val chosen = stopId
          onDecide(if (chosen != null) WishVisit.AtStop(Uuid.parse(chosen)) else WishVisit.Unrecorded(if (dated) day else null))
        },
        modifier = Modifier.testTag("unrecordedVisitDecide"),
      ) { Text("決める") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
  )

  if (pickerOpen) {
    VisitDatePickerDialog(
      initial = day,
      latest = today,
      onPick = {
        epochDay = it.toEpochDay()
        pickerOpen = false
      },
      onDismiss = { pickerOpen = false },
    )
  }
}

/** 選べる立ち寄りの一文「11/29(土) 浦安ドライブ」（名前の無い経路は「9:05〜の経路」）。日付は立ち寄りの到着の日。 */
internal fun wishVisitStopLabel(visit: PlaceVisit, today: LocalDate = LocalDate.now()): String {
  val track = visit.trackName?.trim()?.takeIf { it.isNotEmpty() } ?: "${DateFormatters.shortTime(visit.outingDate)}〜の経路"
  return "${DateFormatters.shortDate(visit.arrivalTime, today)} $track"
}

@Composable
private fun SectionLabel(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = PathlySpacing.md),
  )
}

@Composable
private fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit, tag: String, enabled: Boolean = true, note: String? = null) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(enabled = enabled, onClick = onClick)
      .testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = onClick, enabled = enabled)
    Text(
      text = text,
      style = MaterialTheme.typography.bodyLarge,
      color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f, fill = false),
    )
    note?.let {
      Text(
        text = it,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = PathlySpacing.sm),
      )
    }
  }
}

/** 押せない行の文字の濃さ（Material の無効な内容と同じ）。 */
private const val DISABLED_ALPHA = 0.38f

/** 行った日のカレンダー。[latest]（今日）より後は選べない。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisitDatePickerDialog(initial: LocalDate, latest: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
  val pickerState = rememberDatePickerState(
    initialSelectedDateMillis = initial.utcMillis(),
    yearRange = IntRange(EARLIEST_YEAR, latest.year),
    selectableDates = object : SelectableDates {
      override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= latest.utcMillis()
      override fun isSelectableYear(year: Int): Boolean = year <= latest.year
    },
  )
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        onClick = { pickerState.selectedDateMillis?.let { onPick(it.utcLocalDate()) } },
        enabled = pickerState.selectedDateMillis != null,
        modifier = Modifier.testTag("unrecordedVisitDatePickerConfirm"),
      ) { Text("決める") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
  ) {
    DatePicker(
      state = pickerState,
      title = { Text("行った日", modifier = Modifier.padding(start = PathlySpacing.xl, top = PathlySpacing.md)) },
    )
  }
}

/** カレンダーで遡れる最初の年（ずっと前に行った場所のため、広く取る）。 */
private const val EARLIEST_YEAR = 1950

private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.utcLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
