package com.pathly.presentation.history

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.PointOfInterest
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.R
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSegments
import com.pathly.domain.usecase.StopCandidate
import com.pathly.presentation.common.DefaultMapLocation
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.ManualPickMapMarker
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.MapMarker
import com.pathly.presentation.common.MapPinMarker
import com.pathly.presentation.common.RouteMapContent
import com.pathly.presentation.common.formatStay
import com.pathly.presentation.history.photos.PhotoMapMarkers
import com.pathly.presentation.history.photos.PhotoMapPin
import com.pathly.presentation.history.photos.PhotoMapPoint
import com.pathly.presentation.history.photos.photoFitPaddingPx
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.util.DateFormatters

// 経路詳細の地図。軌跡・立ち寄り・候補・手動追加のハイライトを重ねて描く。

// 経路の全体に合わせるときの余白（px）。線の端が画面の縁に掛からないようにする。
private const val TRACK_FIT_PADDING_PX = 80

// 写真の印の高さ（立ち寄りの上に持ち上げたもの）が入る余白。
private val PHOTO_FIT_PADDING = 96.dp

/** 経路の線（補正後の点）と立ち寄りの場所が全部入る範囲。どちらも無ければ null。 */
internal fun trackBounds(points: List<GpsPoint>, stops: List<StopView>): LatLngBounds? {
  if (points.isEmpty() && stops.isEmpty()) return null
  val builder = LatLngBounds.Builder()
  points.forEach { builder.include(LatLng(it.latitude, it.longitude)) }
  stops.forEach { builder.include(LatLng(it.place.latitude, it.place.longitude)) }
  return builder.build()
}

@Composable
internal fun TrackMapView(
  track: TrackView,
  displayPoints: List<GpsPoint>,
  // 吹き出しの開閉。シートと一緒に閉じられるよう、状態は画面側が持つ。
  infoWindow: MapInfoWindowState,
  modifier: Modifier = Modifier,
  stops: List<StopView> = emptyList(),
  currentStop: StopView? = null,
  currentStopSegment: List<GpsPoint> = emptyList(),
  candidates: List<StopCandidate> = emptyList(),
  showRawOverlay: Boolean = false,
  // 調整モードで重ねる以前の補正（#493 の見比べ用。PR を出す前に消す）。
  legacyOverlay: List<GpsPoint> = emptyList(),
  manualPickTarget: LatLng? = null,
  highlightPoints: List<GpsPoint> = emptyList(),
  stopSegments: List<List<GpsPoint>> = emptyList(),
  registeredPlaces: List<RegisteredPlace> = emptyList(),
  focusTarget: LatLng? = null,
  focusNonce: Int = 0,
  // 「経路の全体を見る」の合図。変わるたびに、経路の線と立ち寄りが全部入るまで地図を合わせ直す。
  fitNonce: Int = 0,
  contentPadding: PaddingValues = PaddingValues(0.dp),
  // 端末の現在地の点を出すか（位置情報の許可があるときだけ true にする）。
  showMyLocation: Boolean = false,
  onPoiClick: (PointOfInterest) -> Unit = {},
  onMapClick: (LatLng) -> Unit = {},
  onStopClick: (StopView) -> Unit = {},
  // 立ち寄りの吹き出しの「場所を選び直す ›」。選び直せない間は null（→ [RouteMapContent]）。
  onStopReassign: ((StopView) -> Unit)? = null,
  onRegisteredPlaceClick: (RegisteredPlace) -> Unit = {},
  // 地図に出す写真と、印を押したとき。
  photoPoints: List<PhotoMapPoint> = emptyList(),
  onPhotoClick: (PhotoMapPin) -> Unit = {},
  // 「移動中」を押したとき、その区間が入るように地図を合わせる。[areaNonce] が変わるたびに合わせる。
  areaTarget: List<LatLng> = emptyList(),
  areaNonce: Int = 0,
  // 地図のカメラ。映っている範囲を読みたい画面は自分で作って渡す。
  cameraPositionState: CameraPositionState = rememberCameraPositionState(),
) {
  // カメラ範囲はトラック読み込み時に合わせる（スライダー操作では動かさない）。地図の大きさが決まる前に範囲を合わせると
  // 外れた所が映る（起動して最初に開いたとき）ので、地図の読み込みが終わったときにもう一度合わせる。読み込みの知らせは
  // 通信できないと来ないことがあるので、待たずに 1 回目も合わせる。
  var mapLoaded by remember { mutableStateOf(false) }
  // 範囲を合わせるときの余白。写真の印は指す点より上に大きく出るので、写真があるときは広げて上のバーに隠れないようにする。
  var mapSize by remember { mutableStateOf(IntSize.Zero) }
  val density = LocalDensity.current
  val layoutDirection = LocalLayoutDirection.current
  fun fitPadding(): Int = with(density) {
    if (photoPoints.isEmpty()) return@with TRACK_FIT_PADDING_PX
    val insets = contentPadding.calculateTopPadding().roundToPx() + contentPadding.calculateBottomPadding().roundToPx()
    val sides = contentPadding.calculateStartPadding(layoutDirection).roundToPx() + contentPadding.calculateEndPadding(layoutDirection).roundToPx()
    photoFitPaddingPx(TRACK_FIT_PADDING_PX, PHOTO_FIT_PADDING.roundToPx(), mapSize.width - sides, mapSize.height - insets)
  }
  LaunchedEffect(track.id, mapLoaded) {
    val bounds = trackBounds(track.smoothedPoints, emptyList())
    if (bounds != null) {
      val update = CameraUpdateFactory.newLatLngBounds(bounds, fitPadding())
      if (mapLoaded) cameraPositionState.move(update) else cameraPositionState.animate(update)
    } else {
      cameraPositionState.position = CameraPosition.fromLatLngZoom(DefaultMapLocation, 12f)
    }
  }

  // 「経路の全体を見る」: 立ち寄りや地図の操作で寄ったあと、経路全体の見え方に戻す。
  // 記録中は、押した時点までの線と立ち寄りで合わせる（その時点の track / stops を読む）。
  LaunchedEffect(fitNonce) {
    if (fitNonce == 0) return@LaunchedEffect
    val bounds = trackBounds(track.smoothedPoints, stops + listOfNotNull(currentStop)) ?: return@LaunchedEffect
    cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, fitPadding()))
  }

  // 立ち寄り一覧のタップで、その場所へズーム＆センタリングする。
  LaunchedEffect(focusNonce) {
    val target = focusTarget ?: return@LaunchedEffect
    if (focusNonce == 0) return@LaunchedEffect
    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(target, 17f))
  }

  LaunchedEffect(areaNonce) {
    if (areaNonce == 0 || areaTarget.isEmpty()) return@LaunchedEffect
    val update = if (areaTarget.distinct().size == 1) {
      CameraUpdateFactory.newLatLngZoom(areaTarget.first(), 17f)
    } else {
      val bounds = LatLngBounds.Builder().apply { areaTarget.forEach { include(it) } }.build()
      CameraUpdateFactory.newLatLngBounds(bounds, fitPadding())
    }
    cameraPositionState.animate(update)
  }

  GoogleMap(
    modifier = modifier.onSizeChanged { mapSize = it },
    cameraPositionState = cameraPositionState,
    contentPadding = contentPadding,
    properties = MapProperties(
      mapType = MapType.NORMAL,
      isMyLocationEnabled = showMyLocation,
    ),
    uiSettings = MapUiSettings(
      zoomControlsEnabled = false,
      compassEnabled = false,
      myLocationButtonEnabled = false,
      mapToolbarEnabled = false,
      zoomGesturesEnabled = true,
      scrollGesturesEnabled = true,
    ),
    onMapLoaded = { mapLoaded = true },
    onPOIClick = onPoiClick,
    onMapClick = onMapClick,
  ) {
    // 調整モードでは生データを紫で重ねて見比べる
    if (showRawOverlay && track.points.size >= 2) {
      // 生データも補正後と同じく、途切れた区間はまたがずに引く（見比べる前提が揃う）。
      val rawSegments = remember(track.points) { TrackSegments.split(track.points) }
      rawSegments.forEach { segment ->
        if (segment.size >= 2) {
          Polyline(
            points = segment.map { LatLng(it.latitude, it.longitude) },
            color = PathlyMapColors.RawTrack,
            width = 10f,
          )
        }
      }
    }

    TrackSegments.split(legacyOverlay).forEach { segment ->
      if (segment.size >= 2) Polyline(points = segment.map { LatLng(it.latitude, it.longitude) }, color = Color.Blue, width = 6f, zIndex = 1f)
    }

    // 軌跡・帯・開始/終了/立ち寄りマーカーは記録画面と共通の描画にまとめる（見た目統一）。
    RouteMapContent(
      track = track,
      displayPoints = displayPoints,
      infoWindow = infoWindow,
      stops = stops,
      stopSegments = stopSegments,
      currentStop = currentStop,
      currentStopSegment = currentStopSegment,
      registeredPlaces = registeredPlaces,
      onStopClick = onStopClick,
      onStopReassign = onStopReassign,
      onRegisteredPlaceClick = onRegisteredPlaceClick,
    )

    PhotoMapMarkers(photoPoints, onClick = onPhotoClick)

    // 再解析の候補（橙のピン）。まだ追加していない＝これから決めるものなので、確定した立ち寄り
    // （紫の丸）とは形で見分ける。
    // 候補も1件ずつ独立させる（立ち寄りマーカーと同じ理由。位置で使い回すと MarkerState が
    // 差し替わってピンが消える）。並びの位置ではなく座標で識別する。
    candidates.forEach { candidate ->
      val d = candidate.detected
      key(d.latitude, d.longitude, d.arrivalTime) {
        val candidateMarkerState = remember(d.latitude, d.longitude) {
          MarkerState(position = LatLng(d.latitude, d.longitude))
        }
        MapMarker(
          "candidate",
          d.latitude,
          d.longitude,
          infoWindow = infoWindow,
          state = candidateMarkerState,
          title = candidate.name ?: "候補（名称未取得）",
          snippet = "${DateFormatters.shortTime(d.arrivalTime)}$LIST_SEPARATOR${formatStay(d.durationMinutes)}",
          bubbleColor = PathlyMapColors.Candidate,
        ) {
          MapPinMarker(bg = PathlyMapColors.Candidate, glyph = R.drawable.ic_help)
        }
      }
    }

    // 手動追加: 選んだ滞在区間を青い太線でハイライトし、経路のどこかを見せる。
    if (highlightPoints.size >= 2) {
      Polyline(
        points = highlightPoints.map { LatLng(it.latitude, it.longitude) },
        color = PathlyMapColors.ManualHighlight,
        width = 14f,
      )
    }

    // 手動追加で指した地点（青いピン）。いま自分で置いている最中のもの。
    manualPickTarget?.let { ManualPickMapMarker(it, infoWindow) }
  }
}
