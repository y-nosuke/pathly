package com.pathly.presentation.history

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.google.android.gms.maps.model.LatLng
import com.pathly.R
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.SheetActionsBar
import com.pathly.presentation.history.photos.PhotoAddRequest
import com.pathly.presentation.history.photos.PhotoSelection
import com.pathly.presentation.history.photos.TrackPhotosUi
import com.pathly.presentation.history.photos.arrangePhotos
import com.pathly.presentation.history.photos.photoMapPoints
import com.pathly.presentation.stops.LiveStopActions
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/**
 * 立ち寄りの一覧のシート（通常モード）。隠しているときは、下部中央に復帰ボタンが出る。
 *
 * 経路への編集（名前・お気に入り・立ち寄りのメモ・期間・削除・まとめる・選び直す・足す・行の場所の名前と行きたい）は下書きに溜まり、確認もスナックバーも出さない。
 * 変えたら、下端に一つ戻す・進める（↶ ↷）と［保存］の行を出す（計画の詳細と同じ形。保存しても画面に残り、書けたら「保存しました」を出す
 * → adr/0081）。
 *
 * @param scope スナックバーを出すスコープ。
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
  liveStop: StopView?,
  edit: TrackEditUi,
  scope: CoroutineScope,
  stopWeather: Map<Uuid, StopWeatherState> = emptyMap(),
  photos: TrackPhotosUi = TrackPhotosUi(),
) {
  val snackbarHostState = state.snackbarHostState
  // 保存しても画面に残り、書けたら「保存しました」を出す（計画・場所の詳細と同じ。書けなかったら失敗を知らせる）。
  val onSave = {
    edit.onSave { saved ->
      if (saved) scope.launch { snackbarHostState.showSnackbar("保存しました", duration = SnackbarDuration.Short) }
    }
  }

  val savedFlags = remember(mapPlaces.places) {
    mapPlaces.places.associate { it.placeId to WishlistFlag.of(it.isWishlisted, it.fulfilledWishCount) }
  }

  val arrangement = remember(stops, photos.photos, track) { arrangePhotos(stops, photos.photos, track.startTime.toInstant(), track.endTime?.toInstant()) }
  // 選べるのは撮影日時のない写真だけ。外した・戻した後に残った選択は数えない。
  val undatedIds = remember(arrangement) { arrangement.inDisplayOrder(stops).filter { it.takenAt == null }.map { it.id } }
  val selectedPhotos = undatedIds.filter { it in state.selectedPhotoIds }
  // 一覧に無くなった写真の選択は捨てる（残すと、見えない選択を解くために戻るが 1 回使われる）。
  LaunchedEffect(undatedIds) {
    state.selectedPhotoIds.retainAll(undatedIds.toSet())
    state.placingPhotoIds.retainAll(undatedIds.toSet())
  }
  // 置き先を選んでいる写真も、一覧に残っているものだけ。
  val placingPhotos = undatedIds.filter { it in state.placingPhotoIds }
  // 写真の帯は、記録が終わった経路に写真が 1 枚もないときだけ出す。読み終える前に出すと、ちらつく。
  val photoBanner = when {
    !photos.loaded || track.isActive || photos.photos.isNotEmpty() -> null
    photos.candidates.photos.isNotEmpty() -> "写真の候補 ${photos.candidates.photos.size}件"
    else -> "このお出掛けの写真を追加"
  }

  FloatingSheet(
    state = sheets.list,
    modifier = Modifier.align(Alignment.BottomCenter),
    restoreLabel = "▲ 詳細を表示",
  ) {
    TrackDetailSheet(
      track = track,
      stops = stops,
      stopWeather = stopWeather,
      photoArrangement = arrangement,
      photoBanner = photoBanner,
      onOpenPhotoAdd = { stop -> state.addingPhotos = PhotoAddRequest(stopId = stop?.id) },
      onOpenPhoto = { state.viewingPhotoId = it.id },
      // 移動中の区間: その時間の経路と、そこに並ぶ写真の地図の位置が入るように映す。
      onFocusInterval = { from, to, photoIds ->
        val points = track.smoothedPoints.filter { !it.timestamp.before(from) && !it.timestamp.after(to) }.map { LatLng(it.latitude, it.longitude) }
        val spots = photoMapPoints(arrangement, stops, track.smoothedPoints, track.startTime.toInstant(), track.endTime?.toInstant())
          .filter { it.photo.id in photoIds }
          .map { LatLng(it.position.latitude, it.position.longitude) }
        if (points.isNotEmpty() || spots.isNotEmpty()) state.focusOnArea(points + spots)
      },
      photoSelection = PhotoSelection(selectedPhotos.toSet(), onToggle = state::togglePhotoSelection),
      onSelectAllPhotos = {
        state.selectedPhotoIds.clear()
        state.selectedPhotoIds.addAll(undatedIds)
      },
      onCancelPhotoSelection = { state.selectedPhotoIds.clear() },
      onMovePhotos = {
        state.placingPhotoIds.clear()
        state.placingPhotoIds.addAll(selectedPhotos)
        state.selectedPhotoIds.clear()
      },
      placingPhotoIds = placingPhotos,
      onCancelPlacing = { state.placingPhotoIds.clear() },
      onDropPhotos = { ids, place, insertion ->
        photos.onInsert(ids, place, insertion)
        state.selectedPhotoIds.clear()
      },
      unresolvedCount = unresolvedCount,
      selectionMode = state.selectionMode,
      selectedStopIds = state.selectedStopIds,
      highlightedStopId = state.highlightedStopId,
      highlightNonce = state.highlightNonce,
      // 行きたいの状態は登録済みの場所の一覧（全場所・DB の変化で流れ直す）から引き、溜めている変更を重ねる。
      savedWishlistFlags = savedFlags,
      wishlistFlags = remember(savedFlags, edit.wishlistFlags) { savedFlags + edit.wishlistFlags },
      onToggleWishlist = stopActions.onToggleWishlist,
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
      onReassignStop = state::reassign,
      onDeleteStop = { stopActions.onDelete(listOf(it.id)) },
      onResolveNames = stopActions.onResolveNames,
      sameFacilityPendingCount = sameFacility.pending.size,
      onOpenSameFacility = sameFacility.onOpen,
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
        state.selectedPhotoIds.clear()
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
        stopActions.onDelete(state.selectedStopIds.toList())
        state.clearSelection()
      },
      onMergeSelected = {
        stopActions.onMerge(state.selectedStopIds.toList())
        state.clearSelection()
      },
    )
    // 変えたら、一つ戻す・進めると［保存］の行を下から出す（計画の詳細と同じ。変更が無いうちは一覧に場所を回す）。
    TrackEditActionsBar(edit = edit, onSave = onSave)
  }
}

/**
 * 経路詳細のシートの下端に固定する操作の行（計画の詳細の操作の行と同じ形 → docs/specs/screens.md の経路詳細）。
 * 左に一つ戻す・進める、右に「保存」。戻す・進めるは、押せないほうも薄く出す（押す所が動かないように）。
 */
@Composable
private fun ColumnScope.TrackEditActionsBar(edit: TrackEditUi, onSave: () -> Unit) {
  SheetActionsBar(
    visible = edit.showsActions,
    leading = {
      OutlinedIconButton(onClick = edit.onUndo, enabled = edit.canUndo && !edit.isSaving, modifier = Modifier.testTag("trackUndo")) {
        Icon(painterResource(R.drawable.ic_undo), contentDescription = "一つ戻す")
      }
      OutlinedIconButton(onClick = edit.onRedo, enabled = edit.canRedo && !edit.isSaving, modifier = Modifier.testTag("trackRedo")) {
        Icon(painterResource(R.drawable.ic_redo), contentDescription = "一つ進める")
      }
    },
  ) {
    // 書いている間は「保存中…」にして、どれも押せなくする（→ adr/0066）。
    Button(onClick = onSave, enabled = edit.hasChanges && !edit.isSaving, modifier = Modifier.testTag("trackSave")) {
      Text(if (edit.isSaving) "保存中…" else "保存", maxLines = 1)
    }
  }
}
