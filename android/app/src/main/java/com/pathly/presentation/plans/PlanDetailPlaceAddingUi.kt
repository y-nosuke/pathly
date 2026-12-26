package com.pathly.presentation.plans

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.pathly.domain.query.PlanView
import com.pathly.presentation.common.toLatLngBounds
import com.pathly.presentation.places.PlaceEditHost
import com.pathly.presentation.places.PlaceEditUi
import com.pathly.presentation.places.PlaceRegisterOptions
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.tracking.RegionMarker
import com.pathly.presentation.tracking.RegionMarkerChips
import com.pathly.presentation.tracking.RegionMarkersState
import com.pathly.presentation.tracking.TrackingMapSearch
import com.pathly.presentation.tracking.VISIBLE_REGION_CHIPS
import com.pathly.ui.theme.PathlySpacing
import kotlinx.coroutines.launch

// 計画の詳細から場所を足す UI（→ docs/specs/plans.md の「場所を足す」）。中身は ViewModel の placeAdding（PlanPlaceAdding）。

/** 地域の目印からその地域の範囲へ寄せ直す（選んだときと同じ合わせ方）。 */
@Composable
internal fun rememberRegionRefit(screen: PlanDetailScreenState, viewModel: PlanDetailViewModel): (RegionMarker) -> Unit {
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  return { region ->
    viewModel.placeAdding.regionMarkers.focus(region.placeId)
    scope.launch {
      screen.cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(region.bounds.toLatLngBounds(), with(density) { FitPadding.roundToPx() }))
    }
  }
}

/** 地域の地名のチップ。地名でその地域へ寄せ直し、× でその目印を外す（記録画面と同じ）。 */
@Composable
internal fun PlanRegionChips(regionMarkers: RegionMarkersState, viewModel: PlanDetailViewModel, onRefit: (RegionMarker) -> Unit) {
  val markers = viewModel.placeAdding.regionMarkers
  RegionMarkerChips(
    markers = regionMarkers.markers,
    focusedPlaceId = regionMarkers.focusedPlaceId,
    onRefit = onRefit,
    onClear = { markers.remove(it.placeId) },
    onClearAll = markers::clear,
    onMove = { region, to -> markers.move(region.placeId, to) },
    onFold = { markers.fold(it.placeId) },
    onBringUp = { markers.bringUp(it.placeId, VISIBLE_REGION_CHIPS - 1) },
  )
}

/**
 * 登録のシートに足すもの: 足す日のチップと「登録して N日目に足す」。登録の結果は ViewModel が足す日に足す（[onRegister] で日を渡す）。
 */
internal fun planRegisterOptions(plan: PlanView, screen: PlanDetailScreenState, onRegister: (day: Int) -> Unit): PlaceRegisterOptions {
  val registerDay = screen.registerDay
  return PlaceRegisterOptions(
    initialWishlist = true,
    registerLabel = if (plan.isDayTrip) "登録して足す" else "登録して ${registerDay}日目に足す",
    // 登録済みの施設は登録し直さないので「登録して」を付けない（その場所を足す）。
    addExistingLabel = if (plan.isDayTrip) "足す" else "${registerDay}日目に足す",
    belowHeading = if (plan.isDayTrip) {
      null
    } else {
      { RegisterDayChips(dayCount = plan.dayCount, selected = screen.registerDay, onSelect = { screen.registerDay = it }) }
    },
    belowHeadingHeight = if (plan.isDayTrip) 0.dp else RegisterDayRowHeight,
    onRegister = { onRegister(if (plan.isDayTrip) 1 else screen.registerDay) },
  )
}

/** 新しく登録する場所のシート。登録済みの施設を選んでも、その場所の編集ではなく登録のシートのまま（その場所を足す）。 */
@Composable
internal fun BoxScope.PlanDetailRegisterSheet(
  plan: PlanView,
  screen: PlanDetailScreenState,
  placeEdit: PlaceEditUi,
  onRegister: (day: Int) -> Unit,
) {
  PlaceEditHost(
    placeEdit = placeEdit,
    target = screen.placeSheetTarget,
    onDismiss = { screen.placeSheetTarget = null },
    onRestoreTarget = { screen.placeSheetTarget = it },
    // 場所の編集を出さないので、お出掛け・計画の行も「立ち寄りに足す」も出ない。
    onOpenTrack = {},
    onOpenPlan = { _, _ -> },
    onAddStop = null,
    mainPlaceId = null,
    registerOptions = planRegisterOptions(plan, screen, onRegister),
    // 場所の削除もここからはできないので、取り消しも出さない。
    snackbarHostState = null,
    modifier = Modifier.align(Alignment.BottomCenter),
    infoWindow = screen.infoWindow,
    sheetState = screen.placeSheetState,
  )
}

/**
 * 地図はそのままに上端へ重ねる検索窓（記録画面と同じ窓）。場所を選んだら登録のシートを出し、地域を選んだら目印を出してその範囲へ移る。
 * 「＋ 足す」から開いていれば、地域を選んでも足す日は残す（移った地域で地図をタップして足すことが多いため）。
 */
@Composable
internal fun BoxScope.PlanDetailMapSearch(
  screen: PlanDetailScreenState,
  viewModel: PlanDetailViewModel,
  regionMarkers: RegionMarkersState,
  mapSearchMode: com.pathly.presentation.tracking.MapSearchMode,
  /** 登録のシートを出す。 */
  onOpenRegister: (PlaceSheetTarget) -> Unit,
  regionChips: @Composable () -> Unit,
) {
  if (!screen.mapSearchOpen) return
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  val adding = viewModel.placeAdding
  TrackingMapSearch(
    registerEnabled = true,
    selectedMode = mapSearchMode,
    onSelectMode = adding::setMapSearchMode,
    bias = screen.mapSearchBias,
    onPredictPlaces = adding::predictPlacesNear,
    onFetchPlace = adding.placeEdit::fetchPlaceResult,
    onPredictRegions = adding::predictRegions,
    onFetchRegion = adding::fetchRegion,
    regionMarkers = regionMarkers,
    onPlaceSelected = { result ->
      screen.mapSearchOpen = false
      onOpenRegister(PlaceSheetTarget.NewSearchResult(result))
    },
    onRegionSelected = { region ->
      screen.mapSearchOpen = false
      adding.regionMarkers.show(region)
      scope.launch {
        screen.cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(region.bounds.toLatLngBounds(), with(density) { FitPadding.roundToPx() }))
      }
    },
    onClose = {
      screen.mapSearchOpen = false
      screen.pendingAddDay = null
    },
    modifier = Modifier.align(Alignment.TopCenter),
    belowModes = regionChips,
  )
}

/** 登録のシートの「足す日」（1日目・2日目…）。横にスクロールする。点はその日の色。 */
@Composable
private fun RegisterDayChips(dayCount: Int, selected: Int, onSelect: (Int) -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(RegisterDayRowHeight)
      .testTag("planRegisterDays"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text("足す日", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.width(PathlySpacing.sm))
    Row(
      modifier = Modifier.horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(PathlySpacing.xs),
    ) {
      (1..dayCount).forEach { d ->
        FilterChip(
          selected = d == selected,
          onClick = { onSelect(d) },
          label = { Text("${d}日目", maxLines = 1) },
          leadingIcon = { DayDot(planDayColor(d)) },
          modifier = Modifier.testTag("planRegisterDay:$d"),
        )
      }
    }
  }
}

/** 登録のシートの「足す日」の行の高さ。 */
private val RegisterDayRowHeight = 48.dp
