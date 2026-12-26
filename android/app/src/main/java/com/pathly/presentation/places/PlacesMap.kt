package com.pathly.presentation.places

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.PointOfInterest
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerState
import com.pathly.R
import com.pathly.domain.gateway.MapRegion
import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.place.Priority
import com.pathly.domain.place.RegionKey
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.settings.PlaceGrouping
import com.pathly.domain.shared.GeoBounds
import com.pathly.presentation.common.ActiveFilter
import com.pathly.presentation.common.ActiveFilterChips
import com.pathly.presentation.common.CategoryFilterSection
import com.pathly.presentation.common.ExpandableListStats
import com.pathly.presentation.common.FilterChoiceSection
import com.pathly.presentation.common.FilterPanelButton
import com.pathly.presentation.common.FilterPanelCloseButton
import com.pathly.presentation.common.ListDisplayMenuButton
import com.pathly.presentation.common.ListFilterPanel
import com.pathly.presentation.common.ListGroupHeader
import com.pathly.presentation.common.ListGroupIndent
import com.pathly.presentation.common.ListGroupRow
import com.pathly.presentation.common.ListHeader
import com.pathly.presentation.common.ListMapCamera
import com.pathly.presentation.common.ListMapLayout
import com.pathly.presentation.common.ListMapMode
import com.pathly.presentation.common.ListMapOverlay
import com.pathly.presentation.common.ListMapToggle
import com.pathly.presentation.common.ListMenuChoice
import com.pathly.presentation.common.ListMenuSectionTitle
import com.pathly.presentation.common.ListToolRow
import com.pathly.presentation.common.MapControls
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.MapMarker
import com.pathly.presentation.common.MapRoundButton
import com.pathly.presentation.common.MapRoundButtonSize
import com.pathly.presentation.common.RegionBoundaries
import com.pathly.presentation.common.RegionFilterSection
import com.pathly.presentation.common.RegionMarkerChip
import com.pathly.presentation.common.RegisteredPlaceMarkers
import com.pathly.presentation.common.ScrollToTopButton
import com.pathly.presentation.common.ScrollToTopButtonClearance
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetRestoreButtonInset
import com.pathly.presentation.common.WishlistFlagButton
import com.pathly.presentation.common.boundaryMapColorScheme
import com.pathly.presentation.common.boundaryMapOptions
import com.pathly.presentation.common.categoryChipLabel
import com.pathly.presentation.common.choiceLabel
import com.pathly.presentation.common.flippedChoice
import com.pathly.presentation.common.heightOf
import com.pathly.presentation.common.listMapSummary
import com.pathly.presentation.common.regionChipLabel
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.common.rememberListMapCamera
import com.pathly.presentation.common.rememberLocationPermitted
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.requestCurrentLatLng
import com.pathly.ui.theme.PathlyElevation
import com.pathly.ui.theme.PathlyMapColors
import com.pathly.ui.theme.PathlySpacing
import com.pathly.ui.theme.PathlyTheme
import com.pathly.util.DateFormatters
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/**
 * 場所タブの地図表示。地図をタブいっぱいに広げ、一覧と同じ見出しとツール行を上に重ねる（たためる）。
 * 右下は地図の操作（絞り込んだ場所をすべて見る・現在地）で、その下の追加の丸（[PlacesListContent] が置く）の上に積む。
 *
 * @param visible false のときは一覧表示の裏に地図だけを残している（重ねるもの・右下の操作は出さない）。
 */
@Composable
internal fun PlacesMapLayout(
  state: PlacesState,
  visible: Boolean,
  camera: ListMapCamera,
  header: @Composable () -> Unit,
  controls: @Composable () -> Unit,
  onViewModeChange: (ListMapMode) -> Unit,
  onControlsCollapsedChange: (Boolean) -> Unit,
  onPlaceClick: (Uuid) -> Unit,
  // 地図で押したものの場所のシート（登録済み＝編集・施設や空き地点＝登録。記録画面・場所詳細の地図と同じ）。
  // [onSheetTargetChange] が null（選ぶモード・テスト）なら、施設や空き地点を押しても何も出さない。
  sheetTarget: PlaceSheetTarget?,
  onSheetTargetChange: ((PlaceSheetTarget?) -> Unit)?,
  placeEdit: PlaceEditUi,
  // 一覧へ切り替える前に聞けるよう、呼び出し側（[PlacesListContent]）が持つ。
  placeUnsaved: PlaceUnsavedChanges,
  onOpenTrack: (trackId: Uuid) -> Unit,
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit,
  focus: PlacesMapFocus?,
  onFocusConsumed: () -> Unit,
  // 境界を描いている地域（描けないときは null）。地図に境界を描き、重ねたものの下に地名のチップを出す。
  boundary: PlacesBoundary?,
  onBoundaryAvailableChange: (Boolean) -> Unit,
  onBoundaryRefit: () -> Unit,
  onBoundaryClear: () -> Unit,
  modifier: Modifier = Modifier,
  mapContent: (@Composable (onSelect: (PlaceSheetTarget) -> Unit) -> Unit)? = null,
  // 選ぶモードで選んでいる場所（マーカーに印を付ける）。
  selectedPlaceIds: Set<Uuid> = emptySet(),
  // 右下の地図の操作を隠す（下の追加のメニューを開いている間。開いた項目と重なるため）。
  mapControlsHidden: Boolean = false,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  // 重ねたものの高さ。地図の上の余白にして、マーカー・範囲合わせ・0 件の文言が隠れないようにする。
  var overlayHeight by remember { mutableStateOf(0.dp) }
  // 位置情報の許可があるときだけ、地図に現在地を出し、右下に現在地のボタンを置く（この画面からは許可を求めない）。
  val hasLocationPermission = rememberLocationPermitted()
  val boundsPaddingPx = with(LocalDensity.current) { PlacesMapBoundsPadding.roundToPx() }
  // マーカーの吹き出し。場所のシートを開いたら閉じる（ほかの地図と同じ）ので、シートと地図の両方から触る。
  val infoWindow = rememberMapInfoWindowState()
  val placeSheetState = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION)
  val sheetOpen = visible && sheetTarget != null
  // 地図の下の余白: シートを開いている間はシートの段（高さそのものを読むと、ドラッグのたびに地図が描き直される）、
  // 閉じている間は右下の追加の丸の分。
  val sheetHeight = placeSheetState.heightOf(placeSheetState.detent)
  val mapBottomPadding = if (sheetOpen) sheetHeight else PlaceAddButtonClearance
  // 押したところへアニメーションで寄せる（画面を移らず、シートの上に見えるように）。
  LaunchedEffect(sheetTarget) {
    val target = sheetTarget?.latLng { id ->
      state.items.firstOrNull { it.place.id == id }?.let { LatLng(it.place.latitude, it.place.longitude) }
    } ?: return@LaunchedEffect
    camera.position.animate(CameraUpdateFactory.newLatLng(target))
  }

  Box(modifier = modifier.fillMaxSize()) {
    if (state.isLoading) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
    } else {
      // 0 件でも地図を出し、文言を上に重ねる。
      PlacesMapView(
        items = state.visibleItems,
        emptyMessage = if (visible && state.visibleItems.isEmpty()) state.emptyMessage() else null,
        onPlaceClick = onPlaceClick,
        selectedPlaceIds = selectedPlaceIds,
        visible = visible,
        camera = camera,
        showMyLocation = hasLocationPermission,
        fitKey = state.mapFitKey(),
        focus = focus,
        onFocusConsumed = onFocusConsumed,
        boundaryPlaceId = boundary?.placeId,
        onBoundaryAvailableChange = onBoundaryAvailableChange,
        infoWindow = infoWindow,
        onPoiClick = onSheetTargetChange?.let { change -> { poi -> change(PlaceSheetTarget.NewPoi(poi)) } },
        onMapClick = onSheetTargetChange?.let { change -> { latLng -> change(PlaceSheetTarget.NewPoint(latLng)) } },
        // 下は右下の追加・現在地の丸（シートを開いている間はシート）の分。マーカーが隠れないように。
        contentPadding = PaddingValues(top = overlayHeight, bottom = mapBottomPadding),
        mapContent = mapContent?.let { content -> { content { onSheetTargetChange?.invoke(it) } } },
      )
    }

    // 一覧表示の裏にいる間は重ねない。高さは前に測った値のままにし、戻ったときに地図の余白が変わって
    // 範囲がずれないようにする。
    if (visible) {
      ListMapOverlay(
        mode = state.viewMode,
        onModeChange = onViewModeChange,
        collapsed = state.controlsCollapsed,
        onCollapsedChange = onControlsCollapsedChange,
        collapsedSummary = listMapSummary("場所", state.activeFilterCount, state.visibleItems.size, state.items.size),
        onHeightChange = { overlayHeight = it },
        header = header,
        controls = controls,
        modifier = Modifier.align(Alignment.TopCenter),
      )

      // 境界を描いている地域のチップ。重ねたもの（たたんだときは上端の帯）のすぐ下の左に出す。
      boundary?.let { b ->
        RegionMarkerChip(
          name = b.name,
          focused = false,
          onRefit = onBoundaryRefit,
          onClear = onBoundaryClear,
          clearDescription = "${b.name}の境界を外す",
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(top = overlayHeight + PathlySpacing.sm, start = PathlySpacing.screenEdge),
        )
      }

      // 右下: 地図の操作（絞り込んだ場所をすべて見る・現在地）。下の追加の丸の上に積む。
      // シートを開いている間は（追加の丸は引っ込むので）シートの上端に沿わせ、フルに広げている間は出さない（場所詳細と同じ）。
      if (!mapControlsHidden && (!sheetOpen || placeSheetState.detent != SheetDetent.FULL)) {
        MapControls(
          bottomInset = when {
            !sheetOpen -> PlaceAddButtonClearance - PathlySpacing.mapEdge
            placeSheetState.detent == SheetDetent.HIDDEN -> SheetRestoreButtonInset
            else -> sheetHeight
          },
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .then(
              if (sheetOpen) {
                Modifier
              } else {
                // 下の追加の丸（56dp・右の余白 16dp）と縦の中心を揃える（丸ボタンは 48dp・右の余白は mapEdge）。
                Modifier.padding(end = PathlySpacing.screenEdge + (PlaceAddButtonSize - MapRoundButtonSize) / 2 - PathlySpacing.mapEdge)
              },
            ),
        ) {
          // 地図を動かした後に、絞り込んだ場所が全部入る範囲へ戻す（開いたとき・絞り込みを変えたときと同じ寄せ方）。
          if (state.visibleItems.isNotEmpty()) {
            MapRoundButton(
              icon = R.drawable.ic_fit,
              contentDescription = "すべての場所を見る",
              onClick = {
                val update = placesFitUpdate(state.visibleItems.map { it.toRegisteredPlace() }, boundsPaddingPx) ?: return@MapRoundButton
                scope.launch { camera.position.animate(update) }
              },
            )
          }
          if (hasLocationPermission) {
            MapRoundButton(
              icon = R.drawable.ic_my_location,
              contentDescription = "現在地へ移動",
              onClick = {
                requestCurrentLatLng(context) { latLng ->
                  // 見ている縮尺は変えず、引いているときだけ寄せる。
                  val zoom = maxOf(camera.position.position.zoom, MY_LOCATION_ZOOM)
                  scope.launch { camera.position.animate(CameraUpdateFactory.newLatLngZoom(latLng, zoom)) }
                }
              },
            )
          }
        }
      }
    }

    // 地図で押したものの場所のシート（記録画面・場所詳細の地図と同じ統一のシート）。保存していない変更は、一覧表示へ
    // 切り替える前に [PlacesListContent] が聞く。それ以外の道で一覧表示に移ったときも聞けるよう、裏にいる間も置いておく
    // （聞いて「編集を続ける」なら地図表示へ戻す）。
    // 削除の取り消し・登録の一言は、場所タブの下のスナックバー（[PlacesListRoute]）が出す。
    if (onSheetTargetChange != null) {
      PlaceEditHost(
        placeEdit = placeEdit,
        target = sheetTarget,
        onDismiss = { onSheetTargetChange(null) },
        onRestoreTarget = { target ->
          onSheetTargetChange(target)
          if (!visible) onViewModeChange(ListMapMode.MAP)
        },
        modifier = Modifier.align(Alignment.BottomCenter),
        infoWindow = infoWindow,
        sheetState = placeSheetState,
        onOpenTrack = onOpenTrack,
        onOpenPlan = onOpenPlan,
        // 記録中の画面ではないので「立ち寄りに足す」は出さない。
        onAddStop = null,
        mainPlaceId = null,
        registerOptions = null,
        snackbarHostState = null,
        unsaved = placeUnsaved,
      )
    }
  }
}

/**
 * 場所タブの地図表示の地図。一覧と同じ絞り込みの結果（[items]）だけをマーカーで出す。見た目はほかの地図の
 * 登録済みの場所と同じ（まとまり・名前のラベルも）。マーカーのタップは [onPlaceClick]（場所のシート・選ぶモードでは選ぶ）、
 * 施設・空き地点のタップは [onPoiClick]・[onMapClick]（登録のシート。null なら何もしない）。
 */
@Composable
private fun PlacesMapView(
  items: List<PlaceListItem>,
  emptyMessage: String?,
  onPlaceClick: (Uuid) -> Unit,
  selectedPlaceIds: Set<Uuid>,
  visible: Boolean,
  camera: ListMapCamera,
  showMyLocation: Boolean,
  // 範囲を合わせる印（[mapFitKey]）。
  fitKey: String,
  // 地域の見出しから地図で見るときの寄せ先。地図の読み込みを待って寄せ、寄せたら [onFocusConsumed]。
  focus: PlacesMapFocus?,
  onFocusConsumed: () -> Unit,
  // 境界を描く地域の Place ID（無ければ null）と、この地図で境界を描けるかの知らせ。
  boundaryPlaceId: String?,
  onBoundaryAvailableChange: (Boolean) -> Unit,
  // マーカーの吹き出し（システムバックで閉じる・場所のシートを開いたら閉じる）。
  infoWindow: MapInfoWindowState,
  onPoiClick: ((PointOfInterest) -> Unit)?,
  onMapClick: ((LatLng) -> Unit)?,
  modifier: Modifier = Modifier,
  // 地図に重ねたもの（見出し・ツール行）の分の余白。範囲合わせ・Google のロゴ・0 件の文言がその下に収まる。
  contentPadding: PaddingValues = PaddingValues(),
  mapContent: (@Composable () -> Unit)? = null,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val places = remember(items) { items.map { it.toRegisteredPlace() } }
  val cameraPositionState = camera.position
  // 一覧表示の裏に回ったら吹き出しを閉じる。見えない吹き出しにバックを吸われないように。
  LaunchedEffect(visible) { if (!visible) infoWindow.close() }

  // 範囲を合わせるのは、地図を初めて開いたときと絞り込みを変えたときだけ（[fitKey]）。詳細から戻ったときや、
  // 一覧表示を挟んで地図に戻ったとき、地図のシートで登録・削除したときは今の範囲のまま（[camera] は地図表示の外で持っている）。
  var fittedFor by camera::fittedFor
  // 範囲（bounds）で合わせるには地図の大きさが決まっている必要があるので、読み込みを待つ。
  var mapLoaded by remember { mutableStateOf(false) }
  val boundsPaddingPx = with(LocalDensity.current) { PlacesMapBoundsPadding.roundToPx() }
  LaunchedEffect(fitKey, mapLoaded) {
    if (!mapLoaded || fitKey == fittedFor) return@LaunchedEffect
    val firstFit = fittedFor == null
    fittedFor = fitKey
    when (places.size) {
      // 0 件: 最初に開いたときだけ現在地あたりへ寄る。絞り込みで 0 件になったときは今の範囲のまま。
      0 -> if (firstFit) {
        requestCurrentLatLng(context) { latLng ->
          // 現在地が返るまでに場所が出てきて範囲を合わせ直していたら、そちらを優先する。
          if (fittedFor != fitKey) return@requestCurrentLatLng
          scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(latLng, 14f)) }
        }
      }

      else -> cameraPositionState.animate(placesFitUpdate(places, boundsPaddingPx) ?: return@LaunchedEffect)
    }
  }
  LaunchedEffect(focus, mapLoaded) {
    if (focus == null || !mapLoaded) return@LaunchedEffect
    // 寄せた後に絞り込みの結果が変わるまでは、全部入る範囲へ合わせ直さない。
    fittedFor = fitKey
    // 寄せている途中で地図を動かされて止まっても片付ける（残ると、同じ地域をもう一度押しても寄らない）。
    try {
      regionFocusUpdate(focus, boundsPaddingPx)?.let { cameraPositionState.animate(it) }
    } finally {
      onFocusConsumed()
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
    if (mapContent != null) {
      mapContent()
    } else {
      GoogleMap(
        modifier = Modifier.fillMaxSize(),
        cameraPositionState = cameraPositionState,
        // マップ ID は境界を描くこの地図にだけ付ける。境界は明るい地図にしか描けないので、描いている間は明るくする（→ ADR 0046）。
        googleMapOptionsFactory = ::boundaryMapOptions,
        mapColorScheme = boundaryMapColorScheme(boundaryPlaceId != null),
        properties = MapProperties(isMyLocationEnabled = showMyLocation),
        uiSettings = MapUiSettings(
          zoomControlsEnabled = false,
          mapToolbarEnabled = false,
          myLocationButtonEnabled = false,
        ),
        contentPadding = contentPadding,
        onMapLoaded = { mapLoaded = true },
        onPOIClick = { poi -> onPoiClick?.invoke(poi) },
        onMapClick = { latLng -> onMapClick?.invoke(latLng) },
      ) {
        RegionBoundaries(
          placeIds = remember(boundaryPlaceId) { setOfNotNull(boundaryPlaceId) },
          onAvailableChange = onBoundaryAvailableChange,
        )
        RegisteredPlaceMarkers(places, infoWindow) { onPlaceClick(it.placeId) }
        // 選ぶモードで選んでいる場所には、マーカーの右上にチェックの印を重ねる（押すと外せる）。
        places.filter { it.placeId in selectedPlaceIds }.forEach { place ->
          val state = remember(place.placeId, place.latitude, place.longitude) { MarkerState(LatLng(place.latitude, place.longitude)) }
          MapMarker(
            "place-selected",
            place.placeId,
            infoWindow = infoWindow,
            state = state,
            anchor = SelectedMarkAnchor,
            zIndex = SELECTED_MARK_Z_INDEX,
            onClick = { onPlaceClick(place.placeId) },
          ) {
            SelectedPlaceMark()
          }
        }
      }
    }
    emptyMessage?.let { message ->
      Box(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentAlignment = Alignment.Center,
      ) {
        Surface(
          shape = MaterialTheme.shapes.small,
          color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
          modifier = Modifier.padding(PathlySpacing.lg),
        ) {
          Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(PathlySpacing.lg),
          )
        }
      }
    }
  }
}

/**
 * [places] が全部入るように寄せるカメラの動き。0 件なら null。1 件は範囲では寄りすぎるので、その場所を中心に
 * 街区が見える程度に寄る。範囲（bounds）で寄せるので、地図の大きさが決まってから（読み込み後に）使う。
 */
private fun placesFitUpdate(places: List<RegisteredPlace>, boundsPaddingPx: Int): CameraUpdate? = when (places.size) {
  0 -> null

  1 -> places.first().let { CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 16f) }

  else -> {
    val bounds = LatLngBounds.builder().apply {
      places.forEach { include(LatLng(it.latitude, it.longitude)) }
    }.build()
    CameraUpdateFactory.newLatLngBounds(bounds, boundsPaddingPx)
  }
}

/**
 * 地図表示の範囲を合わせる印（絞り込みの条件と、0 件かどうか）。これが変わったときだけ、絞り込んだ場所が全部入る範囲へ合わせる。
 * 場所の id ではなく条件にするのは、地図のシートで登録・削除しても、押した所から地図を動かさないため。
 */
internal fun PlacesState.mapFitKey(): String = listOf(
  wishlistFilter.name,
  visitedFilter.name,
  categoryFilter.map { it.toString() }.sorted().joinToString(","),
  regionFilter.map { it.toString() }.sorted().joinToString(","),
  nameQuery.trim(),
  // 0 件から場所が出てきたら（読み込み・初めての登録）合わせる。
  visibleItems.isEmpty().toString(),
).joinToString("|")

/** 地域の見出しから地図で見るときの寄せ先。[places] はその地域の場所、[region] は Places で引いた地域の範囲（引けなければ null）。 */
internal data class PlacesMapFocus(val places: List<RegisteredPlace>, val region: GeoBounds?)

/** 地図に境界を描いている地域。[name] は見出しの地名、[focus] はチップの地名から寄せ直すときの寄せ先。 */
internal data class PlacesBoundary(val placeId: String, val name: String, val focus: PlacesMapFocus)

/** [places] が全部入る範囲（地域の候補を寄せる先）。0 件なら null。 */
internal fun placesBounds(places: List<RegisteredPlace>): GeoBounds? = if (places.isEmpty()) {
  null
} else {
  GeoBounds(
    south = places.minOf { it.latitude },
    west = places.minOf { it.longitude },
    north = places.maxOf { it.latitude },
    east = places.maxOf { it.longitude },
  )
}

/**
 * 地域の見出しから地図で見るときのカメラの動き。地域の範囲がまるごと入るように寄せ、はみ出す場所があれば広げて入れる。
 * 範囲が引けなかったとき・どの場所も範囲に入らない（別の同じ名前の地域を引いた）ときは、その地域の場所が全部入る範囲。
 */
private fun regionFocusUpdate(focus: PlacesMapFocus, boundsPaddingPx: Int): CameraUpdate? {
  val region = focus.region?.let { LatLngBounds(LatLng(it.south, it.west), LatLng(it.north, it.east)) }
  val points = focus.places.map { LatLng(it.latitude, it.longitude) }
  if (region == null || points.none(region::contains)) return placesFitUpdate(focus.places, boundsPaddingPx)
  return CameraUpdateFactory.newLatLngBounds(points.fold(region) { acc, p -> acc.including(p) }, boundsPaddingPx)
}

// 地図表示で絞り込んだ場所が全部入るよう範囲を合わせるときの、端の余白（マーカーと名前が切れないように）。
private val PlacesMapBoundsPadding = 56.dp

// 現在地へ寄せるときの、いちばん引いた縮尺（これより引いていれば寄せる）。
private const val MY_LOCATION_ZOOM = 15f

/** 選ぶモードで選んだ場所の印（緑の丸にチェック）。 */
@Composable
private fun SelectedPlaceMark() {
  Box(
    modifier = Modifier
      .size(22.dp)
      .background(PathlyMapColors.PlaceVisited, CircleShape)
      .border(2.dp, PathlyMapColors.OnMarker, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = painterResource(R.drawable.ic_check_circle),
      contentDescription = "選んだ",
      tint = PathlyMapColors.OnMarker,
      modifier = Modifier.size(16.dp),
    )
  }
}

// 印は、場所のマーカー（下端が場所）の右上に重ねる。
private val SelectedMarkAnchor = Offset(-0.1f, 2.1f)
private const val SELECTED_MARK_Z_INDEX = 10f
