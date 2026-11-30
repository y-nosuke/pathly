package com.pathly.presentation.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow

/**
 * 確認のダイアログ（題・本文・確定・やめる → docs/designs/ui.md の「ボタンとダイアログ」）。
 * 出すかどうかは docs/designs/ui-direction.md の「操作の確定のしかた」（③c: 元に戻せないもの）。
 * 本文には、何が・何件が消えるか、戻せないことを書く。
 *
 * @param destructive 確定が元に戻せない操作（消す・置き換える・停止）ならエラー色の字にする。
 * @param dismissLabel やめる側の文言。「やめる」だと確定と読み違えそうなときだけ、続く方を動詞で渡す（「続ける」）。
 */
@Composable
fun ConfirmDialog(
  title: String,
  text: String,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  destructive: Boolean = false,
  dismissLabel: String = "やめる",
  modifier: Modifier = Modifier,
  confirmTestTag: String? = null,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    modifier = modifier,
    title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    text = { Text(text) },
    confirmButton = {
      TextButton(
        onClick = onConfirm,
        modifier = if (confirmTestTag != null) Modifier.testTag(confirmTestTag) else Modifier,
      ) {
        Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error else Color.Unspecified)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(dismissLabel) }
    },
  )
}
