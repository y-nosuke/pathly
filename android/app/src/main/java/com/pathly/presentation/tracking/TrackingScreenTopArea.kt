package com.pathly.presentation.tracking

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.presentation.common.toLatLngBounds
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.stops.SearchThisAreaButton
import com.pathly.ui.theme.PathlySpacing

/**
 * 「地域へ移動」で出した目印の地名のチップ（左上に縦に並べ、6 つ目からは 1 つにまとめる。縦にドラッグして並べ替える）。
 * 地名でその地域の範囲へ寄せ直し（[onRefit]）、× でその目印を外す（地図は動かさない）。
 */
@Composable
internal fun TrackingRegionChips(regionMarkers: RegionMarkerActions, state: RegionMarkersState, onRefit: (RegionMarker) -> Unit) {
  RegionMarkerChips(
    markers = state.markers,
    focusedPlaceId = state.focusedPlaceId,
    onRefit = onRefit,
    onClear = { region -> regionMarkers.remove(region.placeId) },
    onClearAll = regionMarkers::clear,
    onMove = { region, to -> regionMarkers.move(region.placeId, to) },
    onFold = { region -> regionMarkers.fold(region.placeId) },
    onBringUp = { region -> regionMarkers.bringUp(region.placeId, VISIBLE_REGION_CHIPS - 1) },
  )
}

/**
 * 上の区画（検索の入口・レイヤー）と上の下（今の状態のピル・地名のチップ・1 行の帯）。検索窓を開いている間は窓と重なるので出さない
 * （地名のチップは検索窓の「場所｜地域」の下に出す → [TrackingScreenSearchWindow]）。
 */
@Composable
internal fun BoxScope.TrackingScreenTopArea(
  screen: TrackingScreenState,
  recording: RecordingControlState,
  errorMessage: String?,
  mapPlaces: TrackingMapPlaces,
  mapSearch: TrackingMapSearchActions,
  onOpenBatterySettings: () -> Unit,
  onOpenLocationSettings: () -> Unit,
  regionChips: @Composable () -> Unit,
  onSearchArea: (() -> Unit)? = null,
) {
  if (screen.mapSearchOpen) return
  val show by mapPlaces.show.collectAsStateWithLifecycle()
  val places by mapPlaces.places.collectAsStateWithLifecycle()
  val filter by mapPlaces.filter.collectAsStateWithLifecycle()
  TrackingTopBar(
    showRegisteredPlaces = show,
    registeredPlaces = places,
    mapPlaceFilter = filter,
    onToggleRegisteredPlaces = mapPlaces::toggleShow,
    onMapPlaceFilterChange = mapPlaces::setFilter,
    // 立ち寄りの追加中は登録できないので、検索窓は地域への移動だけになる。
    registerEnabled = screen.manualTarget == null,
    onSearch = {
      screen.openMapSearch()
      mapSearch.start()
    },
    modifier = Modifier.align(Alignment.TopCenter),
  ) {
    // 今の状態のピル（記録中・現在地を取得中）を左寄せで 1 行に。
    Row(
      horizontalArrangement = Arrangement.spacedBy(PathlySpacing.sm),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (recording.isTracking) RecordingStatusPill(startTime = recording.currentTrack?.startTime)
      if (screen.isLocating) LocatingPill()
    }
    // 場所を選ぶシートの間に地図を指で動かしたら、ピルの下の真ん中に「このエリアで探す」（ピル・チップと重ねない）。
    onSearchArea?.let { onClick ->
      Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        SearchThisAreaButton(onClick = onClick)
      }
    }
    regionChips()
    TrackingNotices(
      recording = recording,
      errorMessage = errorMessage,
      onOpenBatterySettings = onOpenBatterySettings,
      onOpenLocationSettings = onOpenLocationSettings,
    )
  }
}

/**
 * 地図はそのままに上端へ重ねる検索窓（施設の登録と地域への移動を 1 つの窓で）。
 *
 * @param onFetchPlace 選んだ施設の中身を取る（場所の編集が受け持つ）。
 */
@Composable
internal fun BoxScope.TrackingScreenSearchWindow(
  screen: TrackingScreenState,
  mapSearch: TrackingMapSearchActions,
  regionMarkers: RegionMarkerActions,
  regionMarkersState: RegionMarkersState,
  onFetchPlace: suspend (placeId: String) -> PlaceSearchResult?,
  regionChips: @Composable () -> Unit,
) {
  if (!screen.mapSearchOpen) return
  val mode by mapSearch.mode.collectAsStateWithLifecycle()
  TrackingMapSearch(
    registerEnabled = screen.manualTarget == null,
    // 「場所｜地域」は前に選んだほうで開く（地域を続けて探すときに選び直さなくてよいように）。
    selectedMode = mode,
    onSelectMode = mapSearch::setMode,
    bias = screen.mapSearchBias,
    onPredictPlaces = mapSearch::predictPlaces,
    onFetchPlace = onFetchPlace,
    onPredictRegions = mapSearch::predictRegions,
    onFetchRegion = mapSearch::fetchRegion,
    regionMarkers = regionMarkersState,
    // 登録: 候補を選んだら閉じて、その場所へ地図を寄せ、場所シートで登録する。
    onPlaceSelected = { result ->
      screen.mapSearchOpen = false
      screen.placeSheetTarget = PlaceSheetTarget.NewSearchResult(result)
      screen.focusOn(LatLng(result.latitude, result.longitude))
    },
    // 地域へ移動: 地名を選んだら閉じて、目印を足し、その地域の範囲が収まるように地図を移す（現在地の追従は止まる）。
    onRegionSelected = { region ->
      screen.mapSearchOpen = false
      regionMarkers.show(region)
      screen.fitTo(region.bounds.toLatLngBounds())
    },
    onClose = { screen.mapSearchOpen = false },
    modifier = Modifier.align(Alignment.TopCenter),
    belowModes = regionChips,
  )
}
