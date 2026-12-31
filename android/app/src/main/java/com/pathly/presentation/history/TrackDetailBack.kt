package com.pathly.presentation.history

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import com.pathly.presentation.common.UnsavedChangesDialog

// 経路詳細のバック: 画面を抜ける戻る（保存していない変更の確認）と、各モード・選択のバック。

/**
 * 経路詳細のバックを登録する。画面を抜けるバックを先に登録し、各モード・選択のバックを後から登録するので、
 * モードの中ではそちらが先に効く（画面を抜けず、モードだけを抜ける）。
 *
 * 保存していない変更があるとき・書いている間だけ、画面を抜けるバックを受けて [TrackDetailScreenState.requestBack] で聞く。
 *
 * @param candidateMode 再解析の候補を選んでいるか。
 */
@Composable
internal fun TrackDetailBackHandlers(
  edit: TrackEditUi,
  state: TrackDetailScreenState,
  candidateMode: Boolean,
  reanalysis: StopReanalysis,
  onBackClick: () -> Unit,
) {
  BackHandler(enabled = edit.hasChanges || state.savingToLeave || edit.isSaving) {
    state.requestBack(edit, onBackClick)
  }
  // 選択モード中は、選択を解除する。
  BackHandler(enabled = state.selectionMode) { state.clearSelection() }
  BackHandler(enabled = state.selectedPhotoIds.isNotEmpty()) { state.selectedPhotoIds.clear() }
  BackHandler(enabled = state.placingPhotoIds.isNotEmpty()) { state.placingPhotoIds.clear() }
  // 候補モード中は、候補選択をやめる。
  BackHandler(enabled = candidateMode) { reanalysis.onDismiss() }
  // 期間の編集中は、編集をやめる。
  BackHandler(enabled = state.durationEditMode) { state.durationEditStop = null }
  // 補正の調整（開発版）は、調整をやめる（入口は ⋮ の中で遠いため）。
  BackHandler(enabled = state.tuningMode) { state.tuningMode = false }
  // 手動追加は2段階で戻す: 地点確定後は地点選択（マップ）に戻すだけ、地点選択中は追加モードを抜ける。
  // 「今ここ」から始めたときは地点選択を通っていないので、一度で抜ける（キャンセルと同じ）。
  BackHandler(enabled = state.manualMode) {
    if (state.manualPick != null) state.cancelManualPick() else state.exitManual()
  }
}

/** 保存していない変更があるまま戻ろうとしたときに、保存するかを聞く。 */
@Composable
internal fun TrackDetailLeaveDialog(
  edit: TrackEditUi,
  state: TrackDetailScreenState,
  onBackClick: () -> Unit,
) {
  if (!state.askingLeave) return
  UnsavedChangesDialog(
    message = "保存しないと、変更は経路に入りません。",
    // 書き終えてから戻る（先に戻ると ViewModel ごと止まり、変更が入らない）。書けなかったら画面に残る
    // （失敗はスナックバーで知らせる。変更は残るので、もう一度保存できる）。
    onSave = { state.saveAndLeave(edit, onBackClick) },
    onDiscard = { state.discardAndLeave(edit, onBackClick) },
    onDismiss = { state.askingLeave = false },
  )
}
