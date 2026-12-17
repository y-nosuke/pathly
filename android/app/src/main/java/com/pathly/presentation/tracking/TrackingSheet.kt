package com.pathly.presentation.tracking

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.SheetLowerTo
import com.pathly.presentation.common.SheetTab
import com.pathly.presentation.common.SheetTabs
import com.pathly.presentation.common.SheetTabsHeight
import com.pathly.presentation.common.formatRecordingKm
import kotlin.uuid.Uuid

/** 記録画面の下のシートのタブ（→ docs/specs/screens.md の「下のシートのタブ」・adr/0057）。 */
enum class TrackingSheetTab(val label: String) {
  /** 記録中の経路（停止中は「記録していません」と開始）。 */
  RECORD("記録"),

  /** この範囲の経路（過去の経路を選んで重ねる）。 */
  TRACKS("履歴"),

  /** 地図に重ねる計画。 */
  PLANS("計画"),
}

/**
 * 記録画面の下のシート。見出しの行の位置に「記録・履歴・計画」のタブを置き、中身を切り替える。タブには地図に重ねている
 * 経路・計画の数を添える。畳むと戻すボタンだけが残り、その文言は今のタブの要約（[restoreLabelOf]）。
 */
@Composable
internal fun TrackingSheet(
  tab: TrackingSheetTab,
  onSelectTab: (TrackingSheetTab) -> Unit,
  sheetState: FloatingSheetState,
  recording: RecordingControlState,
  uiState: TrackingState,
  recordActions: RecordTabActions,
  overlayState: TrackOverlayState,
  trackActions: TrackTabActions,
  planOverlay: PlanOverlayUiState,
  onTogglePlan: (planId: Uuid, on: Boolean) -> Unit,
  modifier: Modifier = Modifier,
  /** タブを行き来する間だけ前のタブの高さに上げているとき、下へ引く・▼ で縮める先（本来の高さ）。 */
  lowerTo: SheetLowerTo? = null,
) {
  val planCount = planOverlay.shownCount
  FloatingSheet(
    state = sheetState,
    modifier = modifier.testTag("trackingRecordSheet"),
    restoreLabel = restoreLabelOf(tab, recording, overlayState.selected.size, planCount),
    lowerTo = lowerTo,
  ) {
    SheetTabs(
      tabs = TrackingSheetTab.entries.map { t ->
        SheetTab(
          label = t.label,
          count = when (t) {
            TrackingSheetTab.RECORD -> 0
            TrackingSheetTab.TRACKS -> overlayState.selected.size
            TrackingSheetTab.PLANS -> planCount
          },
          testTag = "trackingSheetTab_${t.name}",
        )
      },
      selectedIndex = tab.ordinal,
      onSelect = { onSelectTab(TrackingSheetTab.entries[it]) },
    )
    when (tab) {
      TrackingSheetTab.RECORD -> TrackingRecordContent(recording = recording, uiState = uiState, actions = recordActions)

      TrackingSheetTab.TRACKS -> TrackOverlayTabContent(
        state = overlayState,
        onToggle = trackActions.onToggle,
        onFocus = trackActions.onFocus,
        onClearAll = trackActions.onClearAll,
        onResearch = trackActions.onResearch,
      )

      TrackingSheetTab.PLANS -> PlanOverlayTabContent(
        rows = planOverlay.rows,
        sections = planOverlay.choices,
        today = planOverlay.today,
        onToggle = onTogglePlan,
      )
    }
  }
}

/** 「履歴」のタブの操作。 */
internal data class TrackTabActions(
  val onToggle: (TrackView) -> Unit = {},
  val onFocus: (TrackView) -> Unit = {},
  val onClearAll: () -> Unit = {},
  /** そのときの地図の範囲で探し直す。 */
  val onResearch: () -> Unit = {},
)

/** 畳んだときの戻すボタンの文言（今のタブの要約）。 */
internal fun restoreLabelOf(tab: TrackingSheetTab, recording: RecordingControlState, trackCount: Int, planCount: Int): String = when (tab) {
  TrackingSheetTab.RECORD -> if (recording.isTracking) {
    "▲ 記録中$LIST_SEPARATOR${formatRecordingKm(recording.currentTrack?.totalDistanceMeters)}"
  } else {
    "▲ 記録していません"
  }

  TrackingSheetTab.TRACKS -> if (trackCount > 0) "▲ 履歴の経路 ${trackCount}本" else "▲ 履歴の経路"

  TrackingSheetTab.PLANS -> if (planCount > 0) "▲ 計画 ${planCount}件" else "▲ 計画を重ねる"
}

/**
 * 下のシートのハーフの高さ（タブの行を含む）。記録のタブは記録中・停止中・立ち寄りの有無・やることの帯の数で変わり、
 * 履歴・計画のタブは一覧が数行見える高さ。
 */
internal fun trackingSheetHeight(tab: TrackingSheetTab, isTracking: Boolean, hasStops: Boolean, todoCount: Int): Dp = SheetTabsHeight +
  when {
    tab != TrackingSheetTab.RECORD -> TAB_LIST_SHEET_HEIGHT
    !isTracking -> STOPPED_SHEET_HEIGHT
    hasStops -> RECORDING_SHEET_WITH_STOPS_HEIGHT + RECORD_SHEET_TODO_HEIGHT * todoCount
    else -> RECORDING_SHEET_HEIGHT + RECORD_SHEET_TODO_HEIGHT * todoCount
  }

/** 下のシートのフルの高さ（画面に対する割合）。広げないときは null（ハーフとフルが同じ）。 */
internal fun trackingSheetFullFraction(tab: TrackingSheetTab, isTracking: Boolean, hasStops: Boolean): Float? = when {
  tab != TrackingSheetTab.RECORD -> RECORDING_SHEET_FULL_FRACTION
  isTracking && hasStops -> RECORDING_SHEET_FULL_FRACTION
  else -> null
}
