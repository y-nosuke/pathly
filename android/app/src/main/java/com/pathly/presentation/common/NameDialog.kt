package com.pathly.presentation.common

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow

/**
 * 名前を付ける・直すダイアログ（経路・場所で共通 → docs/designs/ui.md の「ボタンとダイアログ」）。
 *
 * 欄は自分で付ける名前だけ。欄の名札（ラベル）に、自分の名前が無いときに出る名前（[defaultName]。経路なら日付、
 * 場所なら Google の名前など）を出す。空のうちは欄の中に薄い字で、打ち始めると枠の上に移るので、自分の名前と見分けられる。
 *
 * - 名前が変わったときだけ［保存］を押せる（名前の無いものを空のまま保存しても何も起きないため）。
 *   名前を消して空にしたときは押せる（既定の名前に戻す）。
 * - [candidateName] があれば、欄が空のときに［[candidateLabel]］で欄に入れられる（少し変えたいだけのときに打ち直さずに済む）。
 *
 * @param emptyHint 空のときに何で表示するか（「空のときは日付で表示します」）。
 * @param confirmLabel 確定のボタンの字。押すとすぐ入るなら「保存」、詳細の画面の［保存］まで待つなら「決める」
 *   （→ docs/designs/ui-direction.md の「操作の確定のしかた」）。
 */
@Composable
fun NameDialog(
  title: String,
  initialName: String,
  defaultName: String,
  emptyHint: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
  candidateName: String? = null,
  candidateLabel: String? = null,
  fieldTestTag: String = "nameField",
  confirmLabel: String = "保存",
) {
  // 開いたまま対象が変わったら（立ち寄り中の場所が入れ替わったなど）、前の対象に打った字を持ち越さない。
  var text by remember(initialName) { mutableStateOf(initialName) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column {
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          singleLine = true,
          label = { Text(defaultName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
          // 欄の中の名札（既定の名前）は、打った字（自分の名前）と見分けられるよう薄くする。
          colors = OutlinedTextFieldDefaults.colors(unfocusedLabelColor = MaterialTheme.colorScheme.outline),
          supportingText = { Text(emptyHint) },
          modifier = Modifier.testTag(fieldTestTag),
        )
        if (candidateLabel != null && !candidateName.isNullOrBlank() && text.isEmpty()) {
          TextButton(onClick = { text = candidateName }) { Text(candidateLabel) }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(text) }, enabled = text.trim() != initialName.trim()) { Text(confirmLabel) }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("やめる") }
    },
  )
}
