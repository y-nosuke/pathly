package com.pathly.presentation.plans

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.pathly.R
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.TrackView
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.SheetActionsBar
import com.pathly.presentation.common.SheetDetent
import com.pathly.ui.theme.PathlyMapColors
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/** 計画のシートで、画面の外へ出る操作（場所・経路の詳細を開く）。 */
internal data class PlanSheetNavigation(
  val onOpenPlace: (placeId: Uuid) -> Unit,
  val onOpenTrack: (trackId: Uuid) -> Unit,
)

/**
 * 計画のシート（日ごとの行・実際のお出掛け）と、下端の操作の行（一つ戻す・進める・下書き・保存）。
 * 登録のシートを出している間は出さない（閉じれば戻る）。
 */
@Composable
internal fun BoxScope.PlanDetailSheet(
  screen: PlanDetailScreenState,
  edit: PlanEditState,
  day: Int?,
  status: PlanStatus?,
  actuals: PlanActualsState,
  liveTrack: TrackView?,
  actualStops: List<ActualStop>,
  showActualTracks: Boolean,
  days: PlanDays,
  viewModel: PlanDetailViewModel,
  onSelectDay: (Int?) -> Unit,
  navigation: PlanSheetNavigation,
) {
  if (screen.placeSheetTarget != null) return
  val detail = edit.detail
  val plan = detail.plan
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  val camera = screen.cameraPositionState
  fun zoomTo(latLng: LatLng) {
    scope.launch { camera.animate(CameraUpdateFactory.newLatLngZoom(latLng, PLACE_ZOOM)) }
  }
  FloatingSheet(
    state = screen.sheetState,
    modifier = Modifier.align(Alignment.BottomCenter),
    restoreLabel = "▲ 計画に戻る",
  ) {
    PlanSheetContent(
      detail = detail,
      forecasts = viewModel.forecasts.byItem.collectAsStateWithLifecycle().value,
      listState = screen.sheetListState,
      selectedDay = day,
      status = status,
      actions = PlanSheetActions(
        onPickPlaces = { screen.dialog = PlanDialog.Places(it) },
        onSearchPlace = {
          screen.openMapSearch(it)
          viewModel.placeAdding.startPlaceSearch()
        },
        onPickOnMap = screen::startPickOnMap,
        onAddMemo = { screen.dialog = PlanDialog.NewMemo(it) },
        onSummaryClick = { screen.dialog = PlanDialog.Dates },
        onNoteClick = { screen.dialog = PlanDialog.Note },
        onDayClick = { onSelectDay(if (day == it) null else it) },
        onRemoveDay = viewModel::removeDay,
        onItemClick = { item ->
          val place = item.place
          if (place == null) screen.dialog = PlanDialog.EditItem(item.id) else zoomTo(LatLng(place.latitude, place.longitude))
        },
        onEdit = { screen.dialog = PlanDialog.EditItem(it.id) },
        onMoveToDay = { screen.dialog = PlanDialog.MoveDay(it.id) },
        onOpenPlace = { item -> item.place?.let { navigation.onOpenPlace(it.placeId) } },
        onRemove = { viewModel.removeItem(it.id) },
        onReorder = viewModel::reorder,
        onOpenTrack = { navigation.onOpenTrack(it.id) },
        onFocusTrack = { track ->
          // 隠していれば出してから寄せる。別の日を選んでいれば、その経路の日（計画の日の外なら「すべて」）に切り替える
          // （選んだ日の経路しか出さないので、そのままだと線の無い所へ寄るだけになる）。
          if (!showActualTracks) viewModel.actuals.toggleShowTracks()
          if (day != null && days.dayOfTrack(track) != day) onSelectDay(days.dayOfTrack(track))
          screen.focusTrack(track.id)
        },
        onStopClick = { stop -> zoomTo(LatLng(stop.stop.place.latitude, stop.stop.place.longitude)) },
        onToggleActuals = viewModel.actuals::toggleShowTracks,
        onUnlinkTrack = { viewModel.setTrackLinked(it.id, linked = false) },
        onLinkTracks = { screen.dialog = PlanDialog.Tracks },
      ),
      actuals = actuals,
      liveDistanceMeters = liveTrack?.totalDistanceMeters,
      trackColorOf = { track -> days.actualColor(days.dayOfTrack(track)) },
      showActuals = showActualTracks,
      actualStops = actualStops,
      // 日付の無い日帰りは、立ち寄りをすべて 1 日目に出す。
      sheetDayOf = { date -> if (plan.startDate == null && plan.isDayTrip) 1 else days.dayOfDate(date) },
      stopColorOf = { stop -> if (stop.live) PathlyMapColors.CurrentStop else days.actualColor(days.dayOfDate(stop.date)) },
    )
    PlanEditActionsBar(
      edit = edit,
      onSaveDraft = { viewModel.saveDraft() },
      onSave = { viewModel.save() },
      onUndo = viewModel::undo,
      onRedo = viewModel::redo,
      modifier = Modifier.onSizeChanged { screen.actionsBarHeight = with(density) { it.height.toDp() } },
    )
  }
}

/**
 * シートを寄せる: 足した後は足した日の見出しへ（行が増えてから。日帰りは末尾へ）、日のチップ・日の見出しを押したらその日の見出しへ。
 * その日の「＋ 足す」が丸ごと見えていれば動かさない（足した行はそのすぐ上に出る）。
 */
@Composable
internal fun PlanSheetScrollEffects(screen: PlanDetailScreenState, detail: PlanDetail, day: Int?) {
  val plan = detail.plan
  val listState = screen.sheetListState
  LaunchedEffect(detail.items.size) {
    val target = screen.scrollToDay ?: return@LaunchedEffect
    screen.scrollToDay = null
    val info = listState.layoutInfo
    if (info.visibleItemsInfo.any { it.key == addEntryKey(target, plan.dayCount) && it.offset + it.size <= info.viewportEndOffset }) return@LaunchedEffect
    val index = if (plan.isDayTrip) listState.layoutInfo.totalItemsCount - 1 else headerIndexOf(detail, target)
    index?.takeIf { it >= 0 }?.let { listState.animateScrollToItem(it) }
  }
  LaunchedEffect(day) {
    if (day == null || plan.isDayTrip) return@LaunchedEffect
    headerIndexOf(detail, day)?.let { listState.animateScrollToItem(it) }
  }
}

/**
 * スナックバーを出す。シートの下端の操作の行（下書き・保存）が出ている間は、その上に出す（取り消しは押すまで残るので、
 * 重なると保存が押せなくなる）。高さは伸び縮みの間ずっと変わるので、読むのはこの小さな関数の中だけにする（画面ごと組み直さないように）。
 */
@Composable
internal fun BoxScope.PlanSnackbarHost(screen: PlanDetailScreenState, snackbarHost: @Composable (Modifier) -> Unit) {
  LiftedSnackbarHost(
    liftBy = { if (screen.placeSheetTarget == null && screen.sheetState.detent != SheetDetent.HIDDEN) screen.actionsBarHeight else 0.dp },
    snackbarHost = snackbarHost,
    modifier = Modifier.align(Alignment.BottomCenter),
  )
}

/** スナックバーを [liftBy] の分（0 より大きければナビゲーションバーの分も）持ち上げて出す。 */
@Composable
private fun LiftedSnackbarHost(liftBy: () -> Dp, snackbarHost: @Composable (Modifier) -> Unit, modifier: Modifier = Modifier) {
  val lift = liftBy()
  snackbarHost(modifier.then(if (lift > 0.dp) Modifier.navigationBarsPadding().padding(bottom = lift) else Modifier))
}

/**
 * 計画のシートの下端に固定する操作の行（場所の詳細の「保存」の行と同じ形 → docs/specs/plans.md の「保存と下書き」）。
 * 押せるものがあるときだけ下から出し、無いうちはその分を一覧に回す。左に一つ戻す・進める、右に「下書き」「保存」。
 * 戻す・進めるは、押せないほうも薄く出す（押す所が動かないように）。
 */
@Composable
internal fun ColumnScope.PlanEditActionsBar(
  edit: PlanEditState,
  onSaveDraft: () -> Unit,
  onSave: () -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SheetActionsBar(
    visible = edit.showsEditActions,
    modifier = modifier,
    leading = {
      OutlinedIconButton(onClick = onUndo, enabled = edit.canUndo && !edit.isSaving, modifier = Modifier.testTag("planUndo")) {
        Icon(painterResource(R.drawable.ic_undo), contentDescription = "一つ戻す")
      }
      OutlinedIconButton(onClick = onRedo, enabled = edit.canRedo && !edit.isSaving, modifier = Modifier.testTag("planRedo")) {
        Icon(painterResource(R.drawable.ic_redo), contentDescription = "一つ進める")
      }
    },
  ) {
    // 保存はせずに下書きに残す（保存済みの計画でも）。
    OutlinedButton(
      onClick = onSaveDraft,
      enabled = edit.hasUnsavedChanges && !edit.isSaving,
      modifier = Modifier.testTag("planSaveDraft"),
    ) {
      Text("下書き", maxLines = 1)
    }
    // 書いている間は「保存中…」にして、どれも押せなくする（→ adr/0066）。
    Button(onClick = onSave, enabled = edit.canSave && !edit.isSaving, modifier = Modifier.testTag("planSave")) {
      Text(if (edit.isSaving) "保存中…" else "保存", maxLines = 1)
    }
  }
}

/** シートの一覧の中の、[day] 日目の見出しの位置（先頭の要約の次から数える）。 */
private fun headerIndexOf(detail: PlanDetail, day: Int): Int? {
  if (day !in 1..detail.plan.dayCount) return null
  // 要約（1）＋ それより前の日ごとに、見出し（前の日の「＋ 足す」を添えて 1）＋ 行の数。予定外の立ち寄りは数えない。
  var index = 1
  for (d in 1 until day) index += 1 + detail.itemsOn(d).size
  return index
}
