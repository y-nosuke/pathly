package com.pathly.presentation.plans

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerState
import com.pathly.R
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.LIST_SEPARATOR
import com.pathly.presentation.common.MapControls
import com.pathly.presentation.common.MapMarker
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.RegionBoundaries
import com.pathly.presentation.common.RegisteredPlaceMarkers
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetRestoreButtonInset
import com.pathly.presentation.common.boundaryMapColorScheme
import com.pathly.presentation.common.boundaryMapOptions
import com.pathly.presentation.common.rememberMarkerIconCache
import com.pathly.presentation.common.requestCurrentLatLng
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.places.SearchPickMarker
import com.pathly.presentation.places.SearchPickState
import com.pathly.presentation.tracking.RegionMarker
import com.pathly.presentation.tracking.RegionMarkerBadge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.uuid.Uuid

/**
 * 計画の詳細の地図（→ docs/specs/plans.md の「計画の詳細」）。計画の場所と線、実際の経路・立ち寄り（「実際も見る」の間）、
 * 登録済みの場所（レイヤー）、検索で選んだ施設、地域の目印と境界を出す。地図・施設のタップは登録のシートを出す。
 */
@Composable
internal fun PlanDetailMap(
  screen: PlanDetailScreenState,
  detail: PlanDetail,
  shown: PlanMapShown,
  days: PlanDays,
  topInset: Dp,
  bottomInset: Dp,
  hasLocationPermission: Boolean,
  /** レイヤーで出している登録済みの場所。 */
  registeredPlaces: List<RegisteredPlace>,
  /** 計画に入っている場所の id（番号の印があるので、検索で選んだ印を重ねない）。 */
  inPlan: Set<Uuid>,
  searchPick: SearchPickState,
  regionMarkers: List<RegionMarker>,
  /** 地図・施設をタップした（登録のシートを出す）。 */
  onOpenRegister: (PlaceSheetTarget) -> Unit,
  /** 登録済みの場所の印を押した（この計画に足すか聞く）。 */
  onRegisteredPlaceClick: (RegisteredPlace) -> Unit,
  onRegionClick: (RegionMarker) -> Unit,
) {
  val plan = detail.plan
  val infoWindow = screen.infoWindow
  val searchResult = (screen.placeSheetTarget as? PlaceSheetTarget.NewSearchResult)?.result
  val regionPlaceIds = remember(regionMarkers) { regionMarkers.map { it.placeId }.toSet() }
  GoogleMap(
    modifier = Modifier.fillMaxSize(),
    cameraPositionState = screen.cameraPositionState,
    contentPadding = PaddingValues(top = topInset, bottom = bottomInset),
    // 地域の境界を描くので、マップ ID を付ける（→ ADR 0046）。境界を出している間はダークモードでも明るくする。
    // 描ける間だけ、目印があるときに地図を明るくする（境界は明るい地図にしか描けない。記録画面と同じ）。
    googleMapOptionsFactory = ::boundaryMapOptions,
    mapColorScheme = boundaryMapColorScheme(screen.boundaryAvailable && regionPlaceIds.isNotEmpty()),
    properties = MapProperties(isMyLocationEnabled = hasLocationPermission),
    uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false, myLocationButtonEnabled = false),
    onMapLoaded = { screen.mapLoaded = true },
    // 地図・施設のタップは、いつでも登録のシートを出す（記録画面・経路詳細と同じ）。
    onMapClick = { onOpenRegister(PlaceSheetTarget.NewPoint(it)) },
    onPOIClick = { onOpenRegister(PlaceSheetTarget.NewPoi(it)) },
  ) {
    // 登録済みの場所（レイヤーで出したとき）。押すと、この計画に足すかを聞く。
    // 検索で選んだ登録済みの施設は下で 1 件だけ出すので、ここでは除く（二重に出さない）。
    RegisteredPlaceMarkers(registeredPlaces.filter { it.placeId != searchPick.place?.placeId }, infoWindow, onRegisteredPlaceClick = onRegisteredPlaceClick)
    // 実際の経路（「実際も見る」の間）。その日の色の実線で、道に沿って描く。計画の線（点線の直線）・マーカーより奥。
    PlanActualTracks(
      lines = shown.lines.map { it.second },
      liveTrack = shown.live?.let { days.actualColor(days.dayOfTrack(it)) to it },
    )
    // 実際の立ち寄り（番号は日ごとに行った順）。
    PlanActualStops(shown.stops, infoWindow, colorOf = { stop -> days.actualColor(days.dayOfDate(stop.date)) })
    // 計画の場所（日の色の番号）と、同じ日の中を順に結ぶ点線の直線（「すべて」のときは日ごとに色を変える）。
    PlanMapItems(
      items = shown.items,
      numbers = detail.placeNumbers,
      infoWindow = infoWindow,
      snippetOf = { item -> listOfNotNull(dayLabel(plan, item.dayIndex).takeIf { !plan.isDayTrip }, itemTimeLine(item)).joinToString(LIST_SEPARATOR).ifEmpty { null } },
      markerZIndex = PLAN_MARKER_Z_INDEX,
    )
    // 検索で選んだ施設の印（地図に施設のアイコンが無いこともあるので示す。記録画面と同じ）。
    searchResult?.takeIf { searchPick.place?.placeId !in inPlan }?.let { SearchPickMarker(it, searchPick, infoWindow) }
    // 検索の「地域」で出した地域の境界（目印と一緒に消える）。
    RegionBoundaries(regionPlaceIds, onAvailableChange = { screen.boundaryAvailable = it })
    // 検索の「地域」で出した目印。押すとその地域の範囲へ寄せ直す（保存しない）。
    val regionIcons = rememberMarkerIconCache()
    regionMarkers.forEach { region ->
      key(region.placeId) {
        val icon = remember(regionIcons, region.name) { regionIcons.createLabeled(null) { RegionMarkerBadge(region.name) } }
        val state = remember(region) { MarkerState(position = LatLng(region.latitude, region.longitude)) }
        MapMarker(icon = icon.icon, infoWindow = infoWindow, state = state, anchor = icon.anchor, onClick = { onRegionClick(region) })
      }
    }
  }
}

/**
 * 地図を寄せる: 出ているものが全部入るように（開いたとき・日を選び直したとき・行が増減したとき・［全体］）、
 * 押した経路へ（線を読み終えてから）、場所の行が無い計画では記録中の経路へ（開いたとき 1 回）、登録のシートを開いた場所へ。
 */
@Composable
internal fun PlanDetailCameraEffects(
  screen: PlanDetailScreenState,
  shown: PlanMapShown,
  fitKey: String,
  liveTrack: TrackView?,
  /** 経路 [trackId] の線の点（読み終えていなければ空）。読むたびに今の値を返す（線を読み終えるのを待つため）。 */
  trackPointsOf: (trackId: Uuid) -> List<LatLng>,
) {
  val camera = screen.cameraPositionState
  val density = LocalDensity.current
  val fitPadding = with(density) { FitPadding.roundToPx() }
  LaunchedEffect(screen.mapLoaded, fitKey, screen.fitRequest) {
    if (!screen.mapLoaded || screen.fittedFor == fitKey) return@LaunchedEffect
    screen.fittedFor = fitKey
    camera.animateTo(shown.fitPoints(), fitPadding)
  }
  // 「実際のお出掛け」の行を押したら、その経路へ寄せる（線を読み終えるのを待つ。待ちきれなければ寄せない）。
  // 寄せる途中で鍵が変わると寄せるのが止まるので、鍵は押したことだけにし、線は中で待つ。
  LaunchedEffect(screen.focusRequest) {
    val id = screen.focusRequest?.first ?: return@LaunchedEffect
    val points = withTimeoutOrNull(FOCUS_WAIT_MILLIS) {
      snapshotFlow { trackPointsOf(id) }.first { it.isNotEmpty() }
    } ?: return@LaunchedEffect
    camera.animateTo(points, fitPadding)
  }
  // 場所の行が無い計画で記録中の経路が結び付いていれば、記録中の経路へ寄せる（開いたとき 1 回。重ねた線が見えるように）。
  val livePoints = liveTrack?.smoothedPoints.orEmpty()
  LaunchedEffect(screen.mapLoaded, livePoints.isNotEmpty(), shown.items.isEmpty()) {
    if (!screen.mapLoaded || screen.fittedLive || livePoints.isEmpty() || shown.items.isNotEmpty()) return@LaunchedEffect
    val bounds = livePoints.fold(LatLngBounds.builder()) { b, p -> b.include(LatLng(p.latitude, p.longitude)) }.build()
    camera.move(CameraUpdateFactory.newLatLngBounds(bounds, fitPadding))
    screen.fittedLive = true
  }
  // 登録のシートを開いた場所へ地図を寄せる（シートの裏に隠れないように）。
  LaunchedEffect(screen.placeSheetTarget) {
    screen.placeSheetTarget?.registerLatLng()?.let { camera.animate(CameraUpdateFactory.newLatLng(it)) }
  }
}

/** [points] が全部入るように寄せる（1 点ならその点へ近づける。無ければ何もしない）。 */
private suspend fun CameraPositionState.animateTo(points: List<LatLng>, paddingPx: Int) {
  when {
    points.isEmpty() -> Unit

    points.distinct().size == 1 -> animate(CameraUpdateFactory.newLatLngZoom(points.first(), PLACE_ZOOM))

    else -> {
      val bounds = points.fold(LatLngBounds.builder()) { b, p -> b.include(p) }.build()
      animate(CameraUpdateFactory.newLatLngBounds(bounds, paddingPx))
    }
  }
}

/** 右下の［全体を見る］［現在地へ移動］（シートを全部まで上げている間は出さない）。 */
@Composable
internal fun BoxScope.PlanDetailMapControls(screen: PlanDetailScreenState, hasFitTarget: Boolean, hasLocationPermission: Boolean) {
  val sheet = screen.activeSheet
  if (sheet.detent == SheetDetent.FULL) return
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  MapControls(
    bottomInset = if (sheet.detent == SheetDetent.HIDDEN) SheetRestoreButtonInset else screen.mapBottomPadding,
    modifier = Modifier.align(Alignment.BottomEnd),
  ) {
    if (hasFitTarget) {
      MapRoundButton(icon = R.drawable.ic_fit, contentDescription = "全体を見る", onClick = screen::fitAll)
    }
    if (hasLocationPermission) {
      MapRoundButton(
        icon = R.drawable.ic_my_location,
        contentDescription = "現在地へ移動",
        onClick = {
          requestCurrentLatLng(context) { latLng ->
            scope.launch { screen.cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(latLng, PLACE_ZOOM)) }
          }
        },
      )
    }
  }
}

/** 登録のシートの対象の地点（地図をそこへ寄せる）。 */
private fun PlaceSheetTarget.registerLatLng(): LatLng? = when (this) {
  is PlaceSheetTarget.NewPoint -> latLng
  is PlaceSheetTarget.NewPoi -> poi.latLng
  is PlaceSheetTarget.NewSearchResult -> LatLng(result.latitude, result.longitude)
  is PlaceSheetTarget.Existing -> null
}

internal val FitPadding = 48.dp
internal const val PLACE_ZOOM = 16f

// 計画の番号のマーカーは、登録済みの場所のマーカーより上に描く。
internal const val PLAN_MARKER_Z_INDEX = 5f

/** 押した経路の線を読み終えるのを待つ長さ。 */
private const val FOCUS_WAIT_MILLIS = 5_000L
