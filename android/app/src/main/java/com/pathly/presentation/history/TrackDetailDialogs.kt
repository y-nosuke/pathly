package com.pathly.presentation.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GpsPoint
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.SameFacilityDialog
import com.pathly.presentation.places.PlaceEditUi
import com.pathly.presentation.places.PlaceNameDialog
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.stops.ManualStopUi
import com.pathly.presentation.stops.StopReassignHost
import com.pathly.presentation.stops.isLive
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import java.util.Locale
import kotlin.uuid.Uuid

// 経路詳細から開くダイアログ群（場所名の編集・立ち寄りメモ・GPS詳細のデバッグ表示）と、そのつなぎ込み。

/**
 * デバッグ用: 生 GPS 点（gps_points）の付随情報を確認するダイアログ。
 * 保存はしているが通常 UI に出していない値（provider / 各種精度 / MSL 高度 / 単調時刻 / mock / extras）を
 * 集計＋点ごとに一覧する。デバッグビルドからのみ開く。
 */
@Composable
internal fun GpsDebugDialog(
  points: List<GpsPoint>,
  onDismiss: () -> Unit,
) {
  fun f(v: Float?): String = v?.let { String.format(Locale.US, "%.1f", it) } ?: "―"
  fun d(v: Double?): String = v?.let { String.format(Locale.US, "%.1f", it) } ?: "―"

  val providers = points.mapNotNull { it.provider }.groupingBy { it }.eachCount()
  val withVertical = points.count { it.verticalAccuracyMeters != null }
  val withMsl = points.count { it.mslAltitudeMeters != null }
  val withExtras = points.count { !it.extrasJson.isNullOrBlank() }
  val mockCount = points.count { it.isMock }
  val accuracies = points.map { it.accuracy }
  val accSummary = if (accuracies.isEmpty()) {
    "―"
  } else {
    "min ${f(accuracies.min())} / 平均 ${f(accuracies.average().toFloat())} / max ${f(accuracies.max())}"
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("GPS詳細（デバッグ）") },
    text = {
      Column {
        // 集計サマリ。
        Text("点数: ${points.size}", style = MaterialTheme.typography.bodySmall)
        Text(
          "provider: " + (providers.entries.joinToString { "${it.key}×${it.value}" }.ifEmpty { "―" }),
          style = MaterialTheme.typography.bodySmall,
        )
        Text("水平精度(m): $accSummary", style = MaterialTheme.typography.bodySmall)
        Text(
          "鉛直精度あり: $withVertical / MSL高度あり: $withMsl / extrasあり: $withExtras / mock: $mockCount",
          style = MaterialTheme.typography.bodySmall,
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = PathlySpacing.sm))

        // 点ごとの明細（多いのでスクロール）。
        LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
          itemsIndexed(points) { i, p ->
            Column(modifier = Modifier.padding(vertical = PathlySpacing.xs)) {
              Text(
                "#$i  ${DateFormatters.timeWithSeconds(p.timestamp)}" +
                  (if (p.isMock) "  [MOCK]" else ""),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "acc=${f(p.accuracy)} vacc=${f(p.verticalAccuracyMeters)} " +
                  "sacc=${f(p.speedAccuracyMetersPerSecond)} bacc=${f(p.bearingAccuracyDegrees)}",
                style = MaterialTheme.typography.bodySmall,
              )
              Text(
                "alt=${d(p.altitude)} msl=${d(p.mslAltitudeMeters)}(±${f(p.mslAltitudeAccuracyMeters)}) " +
                  "spd=${f(p.speed)} brg=${f(p.bearing)}",
                style = MaterialTheme.typography.bodySmall,
              )
              Text(
                "provider=${p.provider ?: "―"}  ert=${p.elapsedRealtimeNanos}",
                style = MaterialTheme.typography.bodySmall,
              )
              if (!p.extrasJson.isNullOrBlank()) {
                Text(
                  "extras=${p.extrasJson}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
  )
}

/** 立ち寄り（訪問）のメモを編集するダイアログ。stop 単位・複数行入力。空で保存すると消える。 */
@Composable
internal fun StopNoteDialog(
  stop: StopView,
  onDismiss: () -> Unit,
  onConfirm: (String?) -> Unit,
) {
  var text by remember(stop.id) { mutableStateOf(stop.note ?: "") }
  // 開いたらすぐ入力できるよう、メモ欄にフォーカスして IME を出す。
  val focusRequester = remember { FocusRequester() }
  LaunchedEffect(Unit) { focusRequester.requestFocus() }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("メモ") },
    text = {
      Column {
        Text(
          text = stop.place.displayName,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(PathlySpacing.sm))
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          placeholder = { Text("この立ち寄りのメモ（例: 限定パフェが美味しかった）") },
          minLines = 3,
          modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(text) }) { Text("保存") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("やめる") }
    },
  )
}

/**
 * 同じ施設の確認待ちを 1 件ずつ聞く（経路詳細と記録画面のシートで共有 → adr/0037）。答えると一覧から外れ、次の 1 件が出る。
 * 名前は一覧の行と同じ表示名で呼ぶ（名前も施設も無い場所は座標）。
 *
 * @param onPickAnother 選び直す: その場所の編集の「Google の施設を選び直す」を開く（場所詳細と同じ）。
 */
@Composable
internal fun SameFacilityReviewDialog(
  sameFacility: SameFacilityReview,
  stops: List<StopView>,
  placeEdit: PlaceEditUi,
  onPickAnother: (placeId: Uuid) -> Unit,
) {
  val firstPending = sameFacility.pending.firstOrNull()?.let { pending ->
    pending.copy(placeName = stops.firstOrNull { it.place.id == pending.placeId }?.place?.displayName ?: pending.placeName)
  }
  if (!sameFacility.dialogOpen || firstPending == null) return
  SameFacilityDialog(
    placeName = firstPending.placeName,
    otherName = firstPending.other.name,
    remaining = sameFacility.pending.size - 1,
    // まとめたら閉じる。開いたままだとスナックバーの「取り消す」が押せない。残りはシートの帯から続けて聞く。
    onMerge = {
      sameFacility.onMerge(firstPending)
      sameFacility.onDismiss()
    },
    onPickAnother = {
      sameFacility.onDismiss()
      onPickAnother(firstPending.placeId)
    },
    onKeepSeparate = { placeEdit.keepAsSeparatePlace(firstPending.placeId) },
    onDismiss = sameFacility.onDismiss,
  )
}

/** 経路詳細のダイアログ（同じ施設の確認待ち・名前・メモ・場所の選び直し・再解析の結果・GPS 詳細）。 */
@Composable
internal fun TrackDetailDialogs(
  track: TrackView,
  stops: List<StopView>,
  state: TrackDetailScreenState,
  stopActions: TrackStopActions,
  reanalysis: StopReanalysis,
  sameFacility: SameFacilityReview,
  placeEdit: PlaceEditUi,
  manualStop: ManualStopUi,
  infoWindow: MapInfoWindowState,
) {
  SameFacilityReviewDialog(
    sameFacility = sameFacility,
    stops = stops,
    placeEdit = placeEdit,
    onPickAnother = { placeId -> state.placeSheetTarget = PlaceSheetTarget.Existing(placeId, openLinkPicker = true) },
  )

  if (state.renamingTrack) {
    RenameTrackDialog(
      initialName = state.trackName(track),
      defaultName = DateFormatters.date(track.startTime),
      // 名前は経路詳細の［保存］で確定する。ダイアログは決めるだけ。
      confirmLabel = "決める",
      onDismiss = { state.renamingTrack = false },
      onConfirm = { name ->
        // 書いている間に決めた名前は受け付けない（書き終えると、保存した名前が入って消えてしまう）。
        if (!state.isSavingName) state.nameEdit = name
        state.renamingTrack = false
      },
    )
  }

  state.editingStop?.let { stop ->
    PlaceNameDialog(
      place = stop.place,
      onDismiss = { state.editingStop = null },
      onConfirm = { name ->
        stopActions.onEditPlaceName(stop.place.id, name)
        state.editingStop = null
      },
    )
  }

  state.editingNoteStop?.let { stop ->
    StopNoteDialog(
      stop = stop,
      onDismiss = { state.editingNoteStop = null },
      onConfirm = { note ->
        if (stop.isLive) stopActions.onEditLiveNote(note) else stopActions.onEditNote(stop.id, note)
        state.editingNoteStop = null
      },
    )
  }

  StopReassignHost(
    stop = state.reassignTarget,
    manualStop = manualStop,
    placeEdit = placeEdit,
    onDismiss = { state.reassignTarget = null },
    infoWindow = infoWindow,
  )

  // 候補ゼロのときだけダイアログで知らせる（候補があればシート＋地図で選ばせる）。
  if (reanalysis.candidates?.isEmpty() == true) {
    AlertDialog(
      onDismissRequest = reanalysis.onDismiss,
      title = { Text("再解析") },
      text = { Text("一覧に無い立ち寄りは見つかりませんでした。") },
      confirmButton = { TextButton(onClick = reanalysis.onDismiss) { Text("閉じる") } },
    )
  }

  if (state.debugInfoOpen) {
    GpsDebugDialog(points = track.points, onDismiss = { state.debugInfoOpen = false })
  }
}
