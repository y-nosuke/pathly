package com.pathly.presentation.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.toPickedFacility
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.usecase.StopCandidate
import com.pathly.presentation.common.CloseInfoWindowWithSheet
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.PlaceNameSearchField
import com.pathly.presentation.common.SheetActionsBar
import com.pathly.presentation.common.SheetContentHorizontalPadding
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.common.formatStay
import com.pathly.presentation.places.PlaceEditUi
import com.pathly.presentation.stops.ManualStopHost
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.ManualStopUi
import com.pathly.presentation.stops.StopDurationSheet
import com.pathly.presentation.stops.isLive
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyShapes
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters

// 地図の上に重ねる下部オーバーレイ群（再解析の候補選択・手動追加の案内と入力）と、各モードのパネルのつなぎ込み。
// いずれも高さを固定し、地図を常に見せたまま操作できるようにしている。

/**
 * 再解析の候補（一覧に無い立ち寄り）を選択して追加する**下部オーバーレイ**。
 * 高さを [height] に固定し、地図の上に重ねる（地図は常に見えたまま）。リストは
 * このカード内で独立スクロールするので、全画面にしなくても下の候補まで届く。
 * 行タップ（[onFocus]）で地図をその候補へ寄せ、名前＋位置で確かめてから選べる。
 */
@Composable
internal fun CandidateOverlay(
  candidates: List<StopCandidate>,
  selectedIndices: List<Int>,
  height: Dp,
  onToggle: (Int) -> Unit,
  onFocus: (StopCandidate) -> Unit,
  onConfirm: () -> Unit,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .height(height),
    shape = PathlyShapes.sheetTop,
    color = MaterialTheme.colorScheme.surface,
    shadowElevation = PathlyElevation.sheet,
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // 見出しの行（スクロールしない）。つまみの行が無いので上に余白を足す。
      SheetHeader(
        title = "一覧に無い立ち寄り ${candidates.size}件",
        subtitle = "オレンジのピンが候補です。行をタップすると地図が寄ります。足すものを選んでください。",
        modifier = Modifier.padding(top = PathlySpacing.sm),
      )
      // 候補リスト（このカード内でスクロール）。
      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = SheetContentHorizontalPadding),
      ) {
        candidates.forEachIndexed { index, candidate ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onFocus(candidate) }
              .padding(vertical = PathlySpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Checkbox(checked = index in selectedIndices, onCheckedChange = { onToggle(index) })
            Column(modifier = Modifier.padding(start = PathlySpacing.xs)) {
              Text(
                text = candidate.name ?: "名称未取得",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "${DateFormatters.shortTime(candidate.detected.arrivalTime)}–" +
                  "${DateFormatters.shortTime(candidate.detected.departureTime)}$LIST_SEPARATOR${formatStay(candidate.detected.durationMinutes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
      // 下端の操作の行（スクロールしない）。
      SheetActionsBar(visible = true) {
        TextButton(onClick = onCancel) { Text("やめる") }
        Button(
          onClick = onConfirm,
          enabled = selectedIndices.isNotEmpty(),
        ) { Text("足す（${selectedIndices.size}件）") }
      }
    }
  }
}

/** 手動追加モードで地点を指す前に出す案内バー（下部・細め）。 */
@Composable
internal fun ManualPickPrompt(
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
  // 名前での施設検索（両方そろったときだけ検索欄を出す）。地図に出ていない施設用。
  onSearchPredictions: (suspend (String) -> List<PlacePrediction>)? = null,
  onFetchPrediction: (suspend (String) -> PlaceSearchResult?)? = null,
  onPicked: (PlaceSearchResult) -> Unit = {},
) {
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(PathlySpacing.lg),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    shadowElevation = PathlyElevation.sheet,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = SheetContentHorizontalPadding, end = PathlySpacing.sm, top = PathlySpacing.sm, bottom = PathlySpacing.sm),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "立ち寄った地点を地図でタップ（施設はタップで名前も入ります）",
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text("やめる") }
      }
      // 地図に出ていない施設は指しようがないので、名前から選べるようにする。選んだ施設の座標を
      // 指した地点として扱うので、そのあとの流れ（到着・出発の推定、区間の調整）は同じになる。
      if (onSearchPredictions != null && onFetchPrediction != null) {
        PlaceNameSearchField(
          onSearchPredictions = onSearchPredictions,
          onFetchPrediction = onFetchPrediction,
          onPicked = onPicked,
          heading = "地図に出ていない場所は名前で検索",
          modifier = Modifier.padding(end = PathlySpacing.md, top = PathlySpacing.xs, bottom = PathlySpacing.sm),
        )
      }
    }
  }
}

/**
 * 通常モードの外の、各モードのパネル（補正の調整・再解析の候補・手動追加・期間の編集）。どれも地図の上に重ねる。
 *
 * @param editPoints 手動追加・期間の編集で区間を選ぶ軌跡の点（選び始めた時点で固定したもの）。
 * @param candidateOverlayHeight 再解析の候補のオーバーレイの高さ（地図はこの分だけ下を空ける）。
 */
@Composable
internal fun BoxScope.TrackDetailModePanels(
  track: TrackView,
  editPoints: List<GpsPoint>,
  state: TrackDetailScreenState,
  sheets: TrackDetailSheets,
  reanalysis: StopReanalysis,
  candidateOverlayHeight: Dp,
  stopActions: TrackStopActions,
  placeEdit: PlaceEditUi,
  manualStop: ManualStopUi,
  infoWindow: MapInfoWindowState,
  liveStop: StopView?,
  // 場所を選ぶシートの「このエリアで探す」（地図に映っている範囲で引き直す。カメラは画面が持つ）。
  onSearchPickerArea: () -> Unit = {},
) {
  // ---- 補正の調整（デバッグ）: 地図の上に固定高さのパネルで出す ----
  if (state.tuningMode) {
    TuningPanel(track, state)
  }

  // 再解析の候補は、地図を常に見せたまま選べるよう下部の固定オーバーレイに出す（候補があるあいだ）。
  val candidates = reanalysis.candidates
  val selectedCandidates = remember(candidates) {
    mutableStateListOf<Int>().apply { candidates?.let { addAll(it.indices) } }
  }
  if (candidates?.isNotEmpty() == true) {
    CandidateOverlay(
      candidates = candidates,
      selectedIndices = selectedCandidates,
      height = candidateOverlayHeight,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding(),
      onToggle = { index ->
        if (index in selectedCandidates) selectedCandidates.remove(index) else selectedCandidates.add(index)
      },
      onFocus = { candidate -> state.focusOn(LatLng(candidate.detected.latitude, candidate.detected.longitude)) },
      onConfirm = {
        val picked = selectedCandidates.sorted().mapNotNull { candidates.getOrNull(it) }
        reanalysis.onAdd(picked)
      },
      onCancel = reanalysis.onDismiss,
    )
  }

  // 手動追加: 地点を指す前は案内、指したあとは入力＋区間調整のシートを出す。
  ManualAddPanels(editPoints, state, placeEdit, manualStop, infoWindow, liveStop, onSearchPickerArea)

  // 期間の編集: 地図を見ながら滞在区間を調整する（手動追加と同じレンジUI）。
  state.durationEditStop?.let { stop ->
    CloseInfoWindowWithSheet(infoWindow)
    StopDurationSheet(
      stop = stop,
      points = editPoints,
      onConfirm = { arrivalIdx, departureIdx ->
        if (stop.isLive) {
          stopActions.onUpdateLiveArrival(editPoints[arrivalIdx].timestamp)
        } else {
          stopActions.onUpdateDuration(stop.id, editPoints[arrivalIdx].timestamp, editPoints[departureIdx].timestamp)
        }
        state.durationEditStop = null
      },
      arrivalOnly = stop.isLive,
      // 確定した立ち寄りの期間は経路の［保存］まで待つ。立ち寄り中の到着は記録中の集約に入るので、すぐ入る。
      confirmLabel = if (stop.isLive) "保存" else "決める",
      onCancel = { state.durationEditStop = null },
      onRangeChange = { start, end -> state.durationRange = start to end },
      sheetState = sheets.duration,
      modifier = Modifier.align(Alignment.BottomCenter),
    )
  }
}

/**
 * 手動追加: 地点を指す前は案内（名前での検索もできる）、指したあとは入力＋区間調整のシートを出す。
 * 近くに既存の場所があるときの確認は、追加モードを抜けたあとに出るので [ManualStopHost] は常に置く。
 */
@Composable
private fun BoxScope.ManualAddPanels(
  // 到着・出発を選ぶ軌跡の点（選び始めた時点で固定したもの）。
  points: List<GpsPoint>,
  state: TrackDetailScreenState,
  placeEdit: PlaceEditUi,
  manualStop: ManualStopUi,
  infoWindow: MapInfoWindowState,
  liveStop: StopView?,
  onSearchPickerArea: () -> Unit,
) {
  if (state.manualMode && state.manualPick == null) {
    ManualPickPrompt(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding(),
      onCancel = state::exitManual,
      onSearchPredictions = placeEdit::predictPlaces,
      onFetchPrediction = placeEdit::fetchPlaceResult,
      // 名前で選んだ施設は「その施設をタップした」のと同じ扱いにする（座標も施設のもの）。
      // 地図もそこへ寄せて、滞在区間をハイライトで確かめられるようにする。
      onPicked = { result ->
        state.pickManual(
          ManualStopTarget(
            latitude = result.latitude,
            longitude = result.longitude,
            origin = ManualStopOrigin.Poi(result.toPickedFacility()),
          ),
        )
      },
    )
  }
  ManualStopHost(
    manualStop = manualStop,
    placeEdit = placeEdit,
    target = if (state.manualMode) state.manualPick else null,
    picker = state.placePicker,
    points = points,
    onAdded = state::exitManual,
    onCancel = state::cancelManualPick,
    onRangeChange = { start, end -> state.manualRange = start to end },
    modifier = Modifier.align(Alignment.BottomCenter),
    infoWindow = infoWindow,
    liveStop = liveStop,
    onSearchPickerArea = onSearchPickerArea,
  )
}
