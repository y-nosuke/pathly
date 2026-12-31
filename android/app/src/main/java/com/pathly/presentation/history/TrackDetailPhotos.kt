package com.pathly.presentation.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.presentation.history.photos.PhotoAddScreen
import com.pathly.presentation.history.photos.PhotoViewer
import com.pathly.presentation.history.photos.TrackPhotosUi
import com.pathly.presentation.history.photos.arrangePhotos
import com.pathly.util.DateFormatters

// 経路詳細の写真（→ docs/specs/photos.md）: 全画面の重ね物と、候補の読み直し・スナックバー。

/** 写真の追加の一覧・拡大表示・追加中の印。 */
@Composable
internal fun TrackDetailPhotoOverlays(
  track: TrackView,
  stops: List<StopView>,
  state: TrackDetailScreenState,
  photos: TrackPhotosUi,
) {
  val request = state.addingPhotos
  if (request != null) {
    PhotoAddScreen(
      candidates = photos.candidates,
      addedTimes = remember(photos.photos) { photos.photos.mapNotNullTo(HashSet()) { it.takenAt } },
      timeRange = "${DateFormatters.shortTime(track.startTime)}〜${DateFormatters.shortTime(track.endTime ?: track.startTime)}",
      picked = photos.picked,
      onPick = photos.onPick,
      onPickedChecked = photos.onPickedChecked,
      onAdd = { selected ->
        state.addingPhotos = null
        photos.onAdd(selected, request.stopId)
        photos.onAddClosed()
      },
      onPermissionChanged = photos.onRefresh,
      onClose = {
        state.addingPhotos = null
        photos.onAddClosed()
      },
    )
  }

  val viewingId = state.viewingPhotoId
  if (viewingId != null) {
    val arrangement = remember(stops, photos.photos, track) { arrangePhotos(stops, photos.photos, track.startTime.toInstant(), track.endTime?.toInstant()) }
    val ordered = remember(arrangement) { arrangement.inDisplayOrder(stops) }
    val scope = state.viewingScope
    PhotoViewer(
      photos = if (scope == null) ordered else ordered.filter { it.id in scope },
      currentId = viewingId,
      stops = stops,
      stopIdOf = { photo -> arrangement.atStop.entries.firstOrNull { photo in it.value }?.key },
      onCurrentChange = { state.viewingPhotoId = it },
      onSetStop = photos.onSetStop,
      // 拡大表示を閉じて、一覧から置き先を選ぶ。
      onChangePlace = { id ->
        state.viewingPhotoId = null
        state.selectedPhotoIds.clear()
        state.placingPhotoIds.clear()
        state.placingPhotoIds.add(id)
      },
      onRemove = photos.onRemove,
      originals = photos.originals,
      onShowOriginal = photos.onShowOriginal,
      onClose = { state.viewingPhotoId = null },
    )
  }

  // 追加の途中で画面を離れると残りが入らないので、終わるまで操作と戻るを受け付けない。
  if (photos.adding) {
    BackHandler {}
    Surface(color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.3f), modifier = Modifier.fillMaxSize().testTag("photoAdding")) {
      Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
  }
}

/** 画面に戻るたびに候補を読み直し、追加できなかった写真を知らせる。 */
@Composable
internal fun TrackDetailPhotoEffects(track: TrackView, state: TrackDetailScreenState, photos: TrackPhotosUi) {
  // 記録中の経路には写真を追加しない（停止すると出る）。
  LifecycleResumeEffect(track.id, track.endTime) {
    if (!track.isActive) photos.onRefresh()
    onPauseOrDispose {}
  }

  LaunchedEffect(photos.message) {
    val text = photos.message ?: return@LaunchedEffect
    state.snackbarHostState.showSnackbar(text, duration = SnackbarDuration.Short)
    photos.onMessageShown()
  }
}
