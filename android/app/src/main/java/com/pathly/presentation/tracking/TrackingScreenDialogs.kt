package com.pathly.presentation.tracking

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.plans.PlanCompleteDialog
import com.pathly.presentation.stops.ManualStopActions
import com.pathly.presentation.stops.StopEditActions
import com.pathly.presentation.stops.StopReassignHost

/**
 * 記録の始め・終わりに聞くダイアログ: 中断された記録の再開/完了・今日の計画を結び付けるか・結び付いた計画を完了にするか。
 */
@Composable
internal fun TrackingPromptDialogs(
  recordingControl: RecordingControl,
  recording: RecordingControlState,
  planLinkPromptViewModel: PlanLinkPromptViewModel,
  planCompletePromptViewModel: PlanCompletePromptViewModel,
) {
  // 中断された記録の再開/完了を確認するダイアログ
  if (recording.interruptedTrack != null) {
    InterruptedTrackDialog(
      isLocationDisabled = recording.isLocationDisabled,
      onResume = recordingControl::resume,
      onFinish = {
        // 中断していた記録を終えるのも、記録を止めるのと同じ（結び付いた計画を完了にするか聞く）。
        recordingControl.finishInterrupted(onFinished = planCompletePromptViewModel::show)
      },
      onOpenLocationSettings = recordingControl::openLocationSettings,
    )
  }

  // 記録を始めたとき、今日の計画があれば結び付けるかを聞く（→ docs/specs/plans.md の「記録の開始で聞く」）。
  val planLinkPrompt by planLinkPromptViewModel.prompt.collectAsStateWithLifecycle()
  planLinkPrompt?.let { prompt ->
    PlanLinkPromptDialog(
      prompt = prompt,
      onChoose = planLinkPromptViewModel::choose,
      onClose = planLinkPromptViewModel::close,
    )
  }

  // 結び付いた計画の最後の記録を止めたとき、条件に当たれば完了にするか聞く（→ docs/specs/plans.md の「完了にするか聞く」）。
  val planCompletePrompt by planCompletePromptViewModel.prompt.collectAsStateWithLifecycle()
  planCompletePrompt?.let { prompt ->
    PlanCompleteDialog(prompt = prompt, onAnswer = planCompletePromptViewModel::answer)
  }
}

/**
 * 記録中の操作から開くダイアログ: 停止の確認（誤爆防止）・立ち寄りの行と経路の名前から開く編集・同じ施設の確認・場所の選び直し。
 *
 * @param onStopConfirmed 停止の確認で「停止」を選んだとき。
 */
@Composable
internal fun TrackingScreenDialogs(
  screen: TrackingScreenState,
  recording: RecordingControlState,
  uiState: TrackingState,
  stopEdit: StopEditActions,
  placeEdit: PlaceEditActions,
  manualStop: ManualStopActions,
  onRenameTrack: (String) -> Unit,
  onStopConfirmed: () -> Unit,
) {
  if (screen.showStopConfirm) {
    StopTrackingConfirmDialog(
      onConfirm = {
        screen.showStopConfirm = false
        onStopConfirmed()
      },
      onDismiss = { screen.showStopConfirm = false },
    )
  }

  val sameFacilityPending by stopEdit.sameFacilityPending.collectAsStateWithLifecycle()
  val sameFacilityDialogOpen by stopEdit.sameFacilityDialogOpen.collectAsStateWithLifecycle()
  TrackingStopDialogs(
    track = recording.currentTrack,
    stops = uiState.stops,
    editingStop = screen.editingStop,
    editingNoteStop = screen.editingNoteStop,
    renamingTrack = screen.renamingTrack,
    stopEdit = stopEdit,
    sameFacility = stopEdit.sameFacilityReview(sameFacilityPending, sameFacilityDialogOpen),
    placeEdit = placeEdit,
    onRenameTrack = onRenameTrack,
    onPickAnotherFacility = { placeId -> screen.placeSheetTarget = PlaceSheetTarget.Existing(placeId, openLinkPicker = true) },
    onDismissEditingStop = { screen.editingStop = null },
    onDismissEditingNote = { screen.editingNoteStop = null },
    onDismissRename = { screen.renamingTrack = false },
  )

  StopReassignHost(
    stop = screen.reassignTarget,
    manualStop = manualStop,
    placeEdit = placeEdit,
    onDismiss = { screen.reassignTarget = null },
    infoWindow = screen.infoWindow,
  )
}
