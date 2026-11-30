package com.pathly.presentation.common

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/**
 * 「保存」まで待つ編集で、保存していない変更があるまま閉じようとしたときに聞くダイアログ（保存・捨てる・編集を続ける）。
 * 外を押すと編集を続ける。文言と並びは計画の「保存していない変更があります」に揃える
 * （→ docs/designs/ui-direction.md の「操作の確定のしかた」の②）。下書きの選択肢は持たない。
 */
@Composable
fun UnsavedChangesDialog(
  message: String,
  onSave: () -> Unit,
  onDiscard: () -> Unit,
  onDismiss: () -> Unit,
  // 登録前の入力を聞くとき（場所の登録のシート）は「登録」に言い換える。
  title: String = "保存していない変更があります",
  saveLabel: String = "保存",
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(message) },
    confirmButton = {
      Column(horizontalAlignment = Alignment.End) {
        TextButton(onClick = onSave, modifier = Modifier.testTag("unsavedSave")) { Text(saveLabel) }
        TextButton(onClick = onDiscard, modifier = Modifier.testTag("unsavedDiscard")) {
          Text("捨てる", color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onDismiss, modifier = Modifier.testTag("unsavedKeepEditing")) { Text("編集を続ける") }
      }
    },
  )
}
