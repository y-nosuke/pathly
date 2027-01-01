package com.pathly.presentation.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.R
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSmoother
import com.pathly.domain.usecase.StopCandidate
import com.pathly.presentation.common.MapControls
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.MapTopBarInset
import com.pathly.presentation.common.displayName
import com.pathly.presentation.common.requestCurrentLatLng
import com.pathly.presentation.common.stopSegmentPoints
import com.pathly.presentation.history.photos.PhotoItem
import com.pathly.presentation.history.photos.arrangePhotos
import com.pathly.presentation.history.photos.photoMapPoints
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget

/**
 * 経路詳細の地図（全面／edge-to-edge。シートは地図の上に重ねる）。いまのモード（[state]）に合わせて
 * 描くものとタップの意味を切り替える:
 * - 通常: 地図・POI のタップ＝場所シート、立ち寄りのピン＝[onStopSelected]、登録済みのピン＝その場で編集。
 * - 手動追加: どのタップも、その地点を立ち寄りを足す地点にする。
 * - 補正の調整・候補選択・手動追加・期間の編集の間は、立ち寄りの滞在区間の帯を出さない（そちらのハイライトと干渉するため）。
 *
 * @param candidates 再解析の候補（候補選択モードのときだけ渡す）。
 * @param bottomPadding シート・オーバーレイの裏に隠れないよう地図の下端を空ける高さ。
 * @param showMyLocation 端末の現在地を地図に出すか（位置情報の許可があるとき）。
 */
@Composable
internal fun TrackDetailMapLayer(
  track: TrackView,
  stops: List<StopView>,
  currentStop: StopView?,
  candidates: List<StopCandidate>,
  mapPlaces: MapRegisteredPlaces,
  state: TrackDetailScreenState,
  infoWindow: MapInfoWindowState,
  bottomPadding: Dp,
  onStopSelected: (StopView) -> Unit,
  // 立ち寄りの吹き出しの「場所を選び直す ›」。通常表示のときだけ出す。
  onStopReassign: ((StopView) -> Unit)?,
  showMyLocation: Boolean = false,
  // 「このエリアで探す」（場所を選ぶシート）が映っている範囲と中心を読むため、カメラは画面が持つ。
  cameraPositionState: CameraPositionState = rememberCameraPositionState(),
  modifier: Modifier = Modifier,
  // 手動追加・期間の編集で区間を選んでいる軌跡の点（シートと同じもの。記録中は選び始めた時点で固定している）。
  editPoints: List<GpsPoint> = track.smoothedPoints,
  // 地図に出す写真（レイヤーで切ったときは空）。印を押すと、その印の写真を [onPinPhotosSelected] に渡す。
  photos: List<PhotoItem> = emptyList(),
  onPinPhotosSelected: (List<PhotoItem>) -> Unit = {},
) {
  val manualPoints = editPoints
  val tuningMode = state.tuningMode
  val manualMode = state.manualMode
  val candidateMode = candidates.isNotEmpty()
  val durationEditMode = state.durationEditMode
  // 補正調整・候補選択・手動追加・期間の編集の間（通常表示でない間）。
  val specialMode = tuningMode || candidateMode || manualMode || durationEditMode

  // 地図に描く点列。調整モードではスライダーの値で補正する。
  val displayPoints = remember(track, tuningMode, state.tuningParams) {
    if (tuningMode) TrackSmoother.smooth(track.points, state.tuningParams) else track.smoothedPoints
  }
  // 立ち寄りの滞在区間（到着〜出発の軌跡点）。全件を軌跡の下に常時ハイライトする。
  val stopSegments = remember(track.smoothedPoints, stops, specialMode) {
    if (specialMode) {
      emptyList()
    } else {
      stops.mapNotNull { stop ->
        stopSegmentPoints(track.smoothedPoints, stop.arrivalTime, stop.departureTime).takeIf { it.size >= 2 }
      }
    }
  }
  // 立ち寄り中（ライブ）の滞在区間。通常表示のときだけ。
  val currentStopSegment = remember(track.smoothedPoints, currentStop, specialMode) {
    if (specialMode) {
      emptyList()
    } else {
      currentStop?.let { stopSegmentPoints(track.smoothedPoints, it.arrivalTime, it.departureTime) }.orEmpty()
    }
  }
  // 記録中の地図に出すライブ立ち寄り（通常表示のときだけ）。
  val liveCurrentStop = if (specialMode) null else currentStop

  // 写真の印（通常表示のときだけ）。
  val photoPoints = remember(track, stops, photos, specialMode) {
    if (specialMode || photos.isEmpty()) {
      emptyList()
    } else {
      val start = track.startTime.toInstant()
      val end = track.endTime?.toInstant()
      photoMapPoints(arrangePhotos(stops, photos, start, end), stops, track.smoothedPoints, start, end)
    }
  }

  // 手動追加・期間編集で選んでいる滞在区間（到着〜出発）の点列。地図に青くハイライトする。
  val editingRange = when {
    manualMode && state.manualPick != null -> state.manualRange
    durationEditMode -> state.durationRange
    else -> null
  }
  val rangeHighlight = if (editingRange != null && manualPoints.size >= 2) {
    val (start, end) = editingRange
    manualPoints.subList(
      start.coerceIn(0, manualPoints.lastIndex),
      (end + 1).coerceIn(1, manualPoints.size),
    )
  } else {
    emptyList()
  }

  TrackMapView(
    cameraPositionState = cameraPositionState,
    track = track,
    displayPoints = displayPoints,
    infoWindow = infoWindow,
    stops = stops,
    currentStop = liveCurrentStop,
    currentStopSegment = currentStopSegment,
    candidates = if (!manualMode) candidates else emptyList(),
    showRawOverlay = tuningMode,
    legacyOverlay = remember(track, tuningMode) { if (tuningMode) legacySmooth(track.points) else emptyList() },
    // 手動追加で指した地点・場所を選ぶシートで選んだ場所の青いピン。
    manualPickTarget = if (manualMode) state.pickTargetLatLng else null,
    highlightPoints = rangeHighlight,
    stopSegments = stopSegments,
    // この経路の立ち寄り（確定＝紫番号／滞在中＝ティール）と同じ場所は登録済みピンを二重に出さない。
    registeredPlaces = if (mapPlaces.shown) {
      val stopPlaceIds = (stops.map { it.place.id } + listOfNotNull(liveCurrentStop?.place?.id)).toSet()
      // 地図の絞り込みに合う場所だけを出す（まとまり・ラベルも絞った後で作られる）。
      mapPlaces.places.filter { it.placeId !in stopPlaceIds && mapPlaces.filter.matches(it) }
    } else {
      emptyList()
    },
    focusTarget = state.focusTarget,
    focusNonce = state.focusNonce,
    fitNonce = state.fitNonce,
    photoPoints = photoPoints,
    onPhotoClick = { onPinPhotosSelected(it.photos) },
    areaTarget = state.areaTarget,
    areaNonce = state.areaNonce,
    // フォーカスがピンをシート/オーバーレイの裏に隠さないよう、下端を空ける。上は上のバーの分を空け、
    // マーカーを押して地図が寄ったときに吹き出しがバーに被らないようにする。
    contentPadding = PaddingValues(top = MapTopBarInset, bottom = bottomPadding),
    showMyLocation = showMyLocation,
    onPoiClick = { poi ->
      if (manualMode) {
        state.pickManual(ManualStopTarget(poi.latLng.latitude, poi.latLng.longitude, ManualStopOrigin.Poi(PickedFacility.OnMap(poi.placeId, poi.displayName))))
      } else {
        state.placeSheetTarget = PlaceSheetTarget.NewPoi(poi)
        state.focusOn(poi.latLng)
      }
    },
    onMapClick = { latLng ->
      if (manualMode) {
        state.pickManual(ManualStopTarget(latLng.latitude, latLng.longitude, ManualStopOrigin.MapPoint))
      } else {
        state.placeSheetTarget = PlaceSheetTarget.NewPoint(latLng)
        state.focusOn(latLng)
      }
    },
    // 地図の立ち寄りピンをタップ: 手動追加モード＝その場所にもう 1 件立ち寄りを足す（登録済みマーカーと同じ）／
    // 通常＝一覧の該当行を強調＆スクロール（記録画面と統一。選び直しは吹き出しか行の ⋮ から → adr/0095）。
    onStopClick = { stop ->
      if (manualMode) {
        // 場所がまだ無い立ち寄り（下書きで足した・選び直した）のピンは仮の場所（id は立ち寄りの id）を指し、保存のときに
        // その立ち寄りと同じ場所に読み替わる（→ adr/0081）。
        val origin = ManualStopOrigin.ExistingPlace(stop.place.id, stop.place.displayName)
        state.pickManual(ManualStopTarget(stop.place.latitude, stop.place.longitude, origin))
      } else {
        onStopSelected(stop)
      }
    },
    onStopReassign = onStopReassign.takeUnless { specialMode },
    // 登録済みマーカーのタップ: 手動追加モード＝既存placeへ紐付け（滞在調整ありのオーバーレイ）／
    // 通常モード＝場所シートでその場編集（詳細も開ける）。
    onRegisteredPlaceClick = { place ->
      if (manualMode) {
        state.pickManual(
          ManualStopTarget(place.latitude, place.longitude, ManualStopOrigin.ExistingPlace(place.placeId, place.displayName)),
        )
      } else {
        state.placeSheetTarget = PlaceSheetTarget.Existing(place.placeId)
        state.focusOn(LatLng(place.latitude, place.longitude))
      }
    },
    modifier = modifier.fillMaxSize(),
  )
}

/** GPS の点が無い経路のときに地図の代わりに出す案内。 */
@Composable
internal fun NoGpsDataMessage(modifier: Modifier = Modifier) {
  Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = "GPSデータがありません",
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/**
 * 右下の地図の操作: 経路の全体を見る（開いたときの見え方に戻す）と、現在地（許可があるときだけ）。
 * 現在地は一度だけ取って寄せる（記録画面のように追従はしない）。
 */
@Composable
internal fun TrackDetailMapControls(
  hasLocationPermission: Boolean,
  onFitTrack: () -> Unit,
  onMyLocation: (LatLng) -> Unit,
  bottomInset: Dp,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  MapControls(bottomInset = bottomInset, modifier = modifier) {
    MapRoundButton(icon = R.drawable.ic_fit, contentDescription = "経路の全体を見る", onClick = onFitTrack)
    if (hasLocationPermission) {
      MapRoundButton(
        icon = R.drawable.ic_my_location,
        contentDescription = "現在地へ移動",
        onClick = { requestCurrentLatLng(context, onMyLocation) },
      )
    }
  }
}
