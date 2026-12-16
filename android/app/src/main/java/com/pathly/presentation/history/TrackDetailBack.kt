package com.pathly.presentation.history

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.UnsavedChangesDialog

// 経路詳細のバック: 画面を抜ける戻る（保存していない名前の確認）と、各モード・選択のバック。

/**
 * 経路詳細のバックを登録する。画面を抜けるバックを先に登録し、各モード・選択のバックを後から登録するので、
 * モードの中ではそちらが先に効く（画面を抜けず、モードだけを抜ける）。
 *
 * 保存していない名前があるときだけ、画面を抜けるバックを受けて [TrackDetailScreenState.requestBack] で聞く。
 * 保存して見出しの名前が入ったら（ほかの画面で同じ名前に直したときも）、手元の名前は消す。
 *
 * @param candidateMode 再解析の候補を選んでいるか。
 */
@Composable
internal fun TrackDetailBackHandlers(
  track: TrackView,
  state: TrackDetailScreenState,
  candidateMode: Boolean,
  reanalysis: StopReanalysis,
  onBackClick: () -> Unit,
) {
  LaunchedEffect(track.name) {
    if (state.nameEdit != null && !state.hasNameChange(track)) state.nameEdit = null
  }
  BackHandler(enabled = state.hasNameChange(track) || state.savingToLeave || state.isSavingName) {
    state.requestBack(track, onBackClick)
  }
  // 選択モード中は、選択を解除する。
  BackHandler(enabled = state.selectionMode) { state.clearSelection() }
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

/** 保存していない名前があるまま戻ろうとしたときに、保存するかを聞く。 */
@Composable
internal fun TrackDetailLeaveDialog(
  track: TrackView,
  state: TrackDetailScreenState,
  onRenameTrack: (name: String, onDone: (saved: Boolean) -> Unit) -> Unit,
  onBackClick: () -> Unit,
) {
  if (!state.askingLeave) return
  UnsavedChangesDialog(
    message = "保存しないと、決めた名前は経路に入りません。",
    // 書き終えてから戻る（先に戻ると ViewModel ごと止まり、名前が入らない）。書けなかったら画面に残る
    // （失敗はスナックバーで知らせる。決めた名前は残るので、もう一度保存できる）。
    onSave = { state.saveAndLeave(track, onRenameTrack, onBackClick) },
    onDiscard = { state.discardAndLeave(onBackClick) },
    onDismiss = { state.askingLeave = false },
  )
}
