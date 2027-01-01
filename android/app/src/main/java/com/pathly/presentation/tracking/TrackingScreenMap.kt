package com.pathly.presentation.tracking

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.MapTopBarInset
import com.pathly.presentation.common.displayName
import com.pathly.presentation.common.mapContentInset
import com.pathly.presentation.common.mapControlsInset
import com.pathly.presentation.common.mapPaddingAboveFloatingToolbar
import com.pathly.presentation.common.toLatLngBounds
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.places.SearchPickState
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import kotlin.uuid.Uuid

/** 記録画面の地図に出す、登録済みの場所のレイヤー（表示 ON のとき、地図の絞り込みに合う場所だけを出す）。 */
internal fun shownRegisteredPlaces(show: Boolean, places: List<RegisteredPlace>, filter: MapPlaceFilter): List<RegisteredPlace> = if (show) places.filter(filter::matches) else emptyList()

/**
 * 記録画面の地図。タップは [TrackingScreenState.onMapTap] で振り分ける（手動追加モードなら立ち寄りを足す地点、通常は場所シート）。
 *
 * @param registeredPlaces 地図に出す登録済みの場所（[shownRegisteredPlaces] で絞った後）。
 * @param regionMarkers 「地域へ移動」で出した目印。
 * @param onRegionMarkerClick 目印のタップ（その地域へ寄せ直す）。
 * @param onFitAllRegions 目印が 2 つ以上のとき、全部が入るように寄せる。
 * @param showAddStopToolbar 立ち寄りを足す浮かぶツールバーが出ているか（地図の下の余白をその上まで空ける）。
 */
@Composable
internal fun TrackingScreenMap(
  screen: TrackingScreenState,
  recording: RecordingControlState,
  uiState: TrackingState,
  overlayTracks: List<OverlayTrack>,
  planOverlays: List<PlanOverlayDrawing>,
  onOpenPlan: (planId: Uuid) -> Unit,
  registeredPlaces: List<RegisteredPlace>,
  searchResult: PlaceSearchResult?,
  searchPick: SearchPickState,
  activeSheet: FloatingSheetState?,
  showAddStopToolbar: Boolean,
  regionMarkers: List<RegionMarker>,
  onRegionMarkerClick: (RegionMarker) -> Unit,
  onFitAllRegions: () -> Unit,
) {
  val isTracking = recording.isTracking
  TrackingMapView(
    hasPermission = recording.hasLocationPermission,
    cameraPositionState = screen.cameraPositionState,
    track = recording.currentTrack,
    currentLocation = recording.currentLocation,
    overlayTracks = overlayTracks,
    planOverlays = planOverlays,
    onOpenPlan = onOpenPlan,
    stops = uiState.stops,
    currentStop = uiState.currentStop,
    infoWindow = screen.infoWindow,
    // 施設は確定しているので、名前と placeId を持ったまま渡す（候補の選び直しは出さない）。通常は場所シート（POI登録）。
    onPoiClick = { poi ->
      screen.onMapTap(isTracking, ManualStopTarget(poi.latLng.latitude, poi.latLng.longitude, ManualStopOrigin.Poi(PickedFacility.OnMap(poi.placeId, poi.displayName)))) {
        screen.placeSheetTarget = PlaceSheetTarget.NewPoi(poi)
      }
    },
    // 通常は場所シート（空き地点の登録）。
    onMapClick = { latLng ->
      screen.onMapTap(isTracking, ManualStopTarget(latLng.latitude, latLng.longitude, ManualStopOrigin.MapPoint)) {
        screen.placeSheetTarget = PlaceSheetTarget.NewPoint(latLng)
      }
    },
    // 立ち寄りマーカー: 手動追加モード＝その場所にもう 1 件立ち寄りを足す（登録済みマーカーと同じ）／
    // 通常＝一覧の該当行を強調＆スクロール（経路詳細と統一。選び直しは吹き出しか行の ⋮ から → adr/0095）。
    onStopClick = { stop ->
      val target = ManualStopTarget(
        stop.place.latitude,
        stop.place.longitude,
        ManualStopOrigin.ExistingPlace(stop.place.id, stop.place.displayName),
      )
      screen.onMapTap(isTracking, target, focusInNormal = false) { screen.highlightStop(stop) }
    },
    onStopReassign = if (screen.canReassignFromMap) screen::reassign else null,
    modifier = Modifier.fillMaxSize(),
    registeredPlaces = registeredPlaces,
    // 手動追加・滞在時間の編集で選んでいる滞在区間。
    manualHighlight = screen.highlightedRange,
    // 手動追加で指した地点・場所を選ぶシートで選んだ場所の青いピン。
    manualPickTarget = screen.pickTargetLatLng,
    // 検索で選んだ場所の印（地図の上に施設アイコンが無いこともあるので示す）。未登録なら青いピン、登録済みならその場所の丸い印。
    searchResult = searchResult.takeIf { screen.manualTarget == null },
    searchPick = searchPick,
    // シートが出ている分だけ可視領域を狭める（ドラッグ中の逐次値ではなく段の確定値）。上は検索窓の分を空け、
    // マーカーを押して地図が寄ったときに吹き出しが検索窓に被らないようにする（ほかの地図の画面と同じ）。
    // 立ち寄りを足す浮かぶツールバーが出ている間は、Google のロゴがその上に来るよう空ける。
    contentPadding = PaddingValues(
      top = MapTopBarInset,
      bottom = activeSheet?.let { if (showAddStopToolbar) it.mapPaddingAboveFloatingToolbar() else it.mapContentInset() } ?: 0.dp,
    ),
    // 右下の現在地ボタンはシートの上端に沿わせる。畳んだシートは戻すボタンの上。
    controlsBottomInset = activeSheet?.mapControlsInset() ?: 0.dp,
    onLocatingChange = { screen.isLocating = it },
    focusTarget = screen.focusTarget,
    focusNonce = screen.focusNonce,
    fitBounds = screen.fitBounds,
    fitNonce = screen.fitNonce,
    // 地域の目印のタップは、チップの地名と同じくその地域へ寄せ直す（外すのはチップの ×）。
    regionMarkers = regionMarkers,
    onRegionMarkerClick = onRegionMarkerClick,
    onFitAllRegions = if (regionMarkers.size >= 2) onFitAllRegions else null,
    // 登録済みマーカーのタップ: 手動追加モード＝既存placeへ紐付け／通常＝場所シート（その場で編集）。
    onRegisteredPlaceClick = { place ->
      val target = ManualStopTarget(place.latitude, place.longitude, ManualStopOrigin.ExistingPlace(place.placeId, place.displayName))
      screen.onMapTap(isTracking, target) { screen.placeSheetTarget = PlaceSheetTarget.Existing(place.placeId) }
    },
  )
}

/** 地域の目印 [markers] が全部入る範囲（無ければ null）。 */
internal fun regionsBounds(markers: List<RegionMarker>) = markers.map { it.bounds }.toLatLngBounds()
