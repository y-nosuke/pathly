package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.pathly.domain.usecase.UnrecordedVisit
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 「記録なしで行った」（→ docs/specs/places.md の「記録の無い訪問で終える」・adr/0064）。
 * 行った日を選ぶか、分からないことにする。選べるのは今日以前ならいつでも（行きたいに入れた日より前も）。
 * ［決める］では溜めるだけで、入るのは場所の編集の「保存」で。
 */
@Composable
internal fun UnrecordedVisitDialog(onDecide: (UnrecordedVisit) -> Unit, onDismiss: () -> Unit, today: LocalDate = LocalDate.now()) {
  var dated by rememberSaveable { mutableStateOf(true) }
  var epochDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
  var pickerOpen by rememberSaveable { mutableStateOf(false) }
  val day = LocalDate.ofEpochDay(epochDay)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("記録なしで行った") },
    text = {
      Column {
        Text(
          text = "行きたいから外し、「行きたいで行った」に 1 回として残します。旗を外す（行かずにやめた）のとは違い、回数に入ります。",
          style = MaterialTheme.typography.bodyMedium,
        )
        ChoiceRow(text = "行った日", selected = dated, onClick = { dated = true }, tag = "unrecordedVisitDated")
        if (dated) {
          OutlinedButton(
            onClick = { pickerOpen = true },
            modifier = Modifier
              .padding(start = PathlySpacing.xl)
              .testTag("unrecordedVisitDate"),
          ) { Text(DateFormatters.shortDate(day, today)) }
        }
        ChoiceRow(text = "日付は分からない", selected = !dated, onClick = { dated = false }, tag = "unrecordedVisitUndated")
      }
    },
    confirmButton = {
      TextButton(
        onClick = { onDecide(UnrecordedVisit(if (dated) day else null)) },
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

@Composable
private fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit, tag: String) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = onClick)
    Text(text, style = MaterialTheme.typography.bodyLarge)
  }
}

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
