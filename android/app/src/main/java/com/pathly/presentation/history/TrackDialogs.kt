package com.pathly.presentation.history

import androidx.compose.runtime.Composable
import com.pathly.presentation.common.NameDialog

// 経路そのものを操作するダイアログ。一覧（HistoryScreen）と詳細（TrackDetailScreen）で共有する。

/**
 * 経路の名前を付ける・直すダイアログ。空で保存すると**未命名に戻る**（→ docs/specs/tracks.md）。
 * 一覧のカードのメニュー・記録のシートからも、詳細のヘッダーからも同じものを開く。一覧・記録のシートでは［保存］ですぐ入り、
 * 詳細では［決める］で閉じて詳細の［保存］で入る（[confirmLabel]。→ docs/designs/ui-direction.md の「操作の確定のしかた」）。
 * 欄の名札（ラベル）に、名前が無いときに見出しになる日付（[defaultName]）を出す（中身は [NameDialog]。場所の名前と同じ形）。
 */
@Composable
internal fun RenameTrackDialog(
  initialName: String,
  defaultName: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
  confirmLabel: String = "保存",
) {
  NameDialog(
    title = "経路の名前",
    initialName = initialName,
    defaultName = defaultName,
    emptyHint = "空のときは日付で表示します",
    onDismiss = onDismiss,
    onConfirm = onConfirm,
    fieldTestTag = "trackNameField",
    confirmLabel = confirmLabel,
  )
}
