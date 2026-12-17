package com.pathly.presentation.history

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.SheetActionsBar
import com.pathly.presentation.stops.LiveStopActions
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/**
 * 立ち寄りの一覧のシート（通常モード）。隠しているときは、下部中央に復帰ボタンが出る。
 *
 * 立ち寄りの削除・統合は確認ダイアログを出さず即時実行し、スナックバーの「取り消す」で元に戻せる。
 * 名前を決めたら、［保存］の行を下から出す（保存しても画面に残り、書けたら「保存しました」を出す）。
 *
 * @param scope スナックバーを出すスコープ。シートが引っ込んでも（モードに入っても）取り消しを受けられるよう、画面のものを渡す。
 * @param liveStop 記録中に開いたときの「立ち寄り中（ライブ）」。
 */
@Composable
internal fun BoxScope.StopListSheet(
  track: TrackView,
  stops: List<StopView>,
  unresolvedCount: Int,
  state: TrackDetailScreenState,
  sheets: TrackDetailSheets,
  stopActions: TrackStopActions,
  sameFacility: SameFacilityReview,
  mapPlaces: MapRegisteredPlaces,
  addStopHereTarget: ManualStopTarget?,
  liveStop: StopView?,
  onRenameTrack: (name: String, onDone: (saved: Boolean) -> Unit) -> Unit,
  scope: CoroutineScope,
) {
  val snackbarHostState = state.snackbarHostState
  val showStopUndo: (String) -> Unit = { text ->
    scope.launch {
      val result = snackbarHostState.showSnackbar(message = text, actionLabel = "取り消す", duration = SnackbarDuration.Short)
      if (result == SnackbarResult.ActionPerformed) stopActions.onUndo()
    }
  }
  val onDelete: (List<Uuid>) -> Unit = { ids ->
    if (ids.isNotEmpty()) {
      stopActions.onDelete(ids)
      showStopUndo("${ids.size}件を削除しました")
    }
  }
  val onMerge: (List<Uuid>) -> Unit = { ids ->
    if (ids.size >= 2) {
      stopActions.onMerge(ids)
      showStopUndo("${ids.size}件をまとめました")
    }
  }
  // 書いている間も［保存］の行は出したまま（「保存中…」）。
  val showSave = state.hasNameChange(track) || state.isSavingName
  val saving = state.isSavingName
  // 保存しても画面に残り、書けたら「保存しました」を出す（計画・場所の詳細と同じ。書けなかったら失敗を知らせる）。
  val onSave = {
    state.saveName(track, onRenameTrack) { saved ->
      if (saved) scope.launch { snackbarHostState.showSnackbar("保存しました", duration = SnackbarDuration.Short) }
    }
  }

  FloatingSheet(
    state = sheets.list,
    modifier = Modifier.align(Alignment.BottomCenter),
    restoreLabel = "▲ 詳細を表示",
  ) {
    TrackDetailSheet(
      track = track,
      stops = stops,
      unresolvedCount = unresolvedCount,
      selectionMode = state.selectionMode,
      selectedStopIds = state.selectedStopIds,
      highlightedStopId = state.highlightedStopId,
      // 行きたいの状態は登録済みの場所の一覧（全場所・DB の変化で流れ直す）から引く。
      wishlistFlags = remember(mapPlaces.places) {
        mapPlaces.places.associate { it.placeId to WishlistFlag.of(it.isWishlisted, it.fulfilledWishCount) }
      },
      onToggleWishlist = { stopActions.onToggleWishlist(it.place.id) },
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
      onFocusStop = state::focusOnStop,
      onEditStop = { state.editingStop = it },
      onEditStopNote = { state.editingNoteStop = it },
      // 期間の編集・場所の選び直しは、対象を地図に出してから始める（地図を見ながら直せるように）。
      onEditStopDuration = {
        state.focusOnStop(it)
        state.durationEditStop = it
      },
      canEditDuration = track.smoothedPoints.size >= 2,
      onReassignStop = {
        state.focusOnStop(it)
        state.reassignTarget = it
      },
      onDeleteStop = { onDelete(listOf(it.id)) },
      onResolveNames = stopActions.onResolveNames,
      sameFacilityPendingCount = sameFacility.pending.size,
      onOpenSameFacility = sameFacility.onOpen,
      onManualAdd = state::startManual,
      // 記録中だけ。現在地を起点にした手動追加のシートを開く（地図で指すモードは通らない）。
      onAddStopHere = if (track.isActive) {
        { addStopHereTarget?.let(state::startManualAt) }
      } else {
        null
      },
      // 立ち寄り中は押せない（今いる立ち寄りを変えるのは、立ち寄り中の行の ⋮ から）。
      addStopHereEnabled = addStopHereTarget != null && liveStop == null,
      liveStop = liveStop,
      liveActions = LiveStopActions(
        onEditNote = { state.editingNoteStop = it },
        onEditName = { state.editingStop = it },
        onEditArrival = {
          state.focusOnStop(it)
          state.durationEditStop = it
        },
        // 場所の選び直しは「今ここを立ち寄り」と同じ候補のシートで（到着はそのまま、場所だけ変わる）。
        onReassign = { stop ->
          state.startManualAt(ManualStopTarget(stop.place.latitude, stop.place.longitude, ManualStopOrigin.CurrentLocation))
        },
        onDismiss = { stopActions.onDismissLive() },
      ),
      onEnterSelection = { stop ->
        state.selectionMode = true
        if (stop.id !in state.selectedStopIds) state.selectedStopIds.add(stop.id)
      },
      onToggleSelect = { stop ->
        if (stop.id in state.selectedStopIds) state.selectedStopIds.remove(stop.id) else state.selectedStopIds.add(stop.id)
      },
      onSelectAll = {
        val allSelected = state.selectedStopIds.size == stops.size
        state.selectedStopIds.clear()
        if (!allSelected) state.selectedStopIds.addAll(stops.map { it.id })
      },
      onCancelSelection = state::clearSelection,
      onDeleteSelected = {
        onDelete(state.selectedStopIds.toList())
        state.clearSelection()
      },
      onMergeSelected = {
        onMerge(state.selectedStopIds.toList())
        state.clearSelection()
      },
    )
    // 名前を決めたら、［保存］の行を下から出す（場所詳細と同じ。変更が無いうちは一覧に場所を回す）。
    SheetActionsBar(visible = showSave) {
      Button(onClick = onSave, enabled = !saving, modifier = Modifier.testTag("trackSave")) { Text(if (saving) "保存中…" else "保存") }
    }
  }
}
