package com.pathly.presentation.plans

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.GpsPoint
import com.pathly.presentation.common.DefaultMapLocation
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.heightOf
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.toGeoBounds
import com.pathly.presentation.places.PLACE_SHEET_PEEK_FRACTION
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.ui.theme.PathlyMapColors
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

/** 計画の詳細で開いているダイアログ・全画面の選び。 */
internal sealed interface PlanDialog {
  /** 見出しから開く名前。 */
  data object Title : PlanDialog

  /** シートの要約の下から開く計画のメモ。 */
  data object Note : PlanDialog
  data object Dates : PlanDialog

  /** 登録済みの場所から選んで [day] 日目に足す。 */
  data class Places(val day: Int) : PlanDialog
  data object Tracks : PlanDialog

  /** 予定の行を [day] 日目に足す。 */
  data class NewMemo(val day: Int) : PlanDialog
  data object Leave : PlanDialog
  data object DiscardDraft : PlanDialog
  data class EditItem(val itemId: Uuid) : PlanDialog
  data class MoveDay(val itemId: Uuid) : PlanDialog

  /** 地図の登録済みの場所を [day] 日目に足すか聞く。 */
  data class AddFromMap(val placeId: Uuid, val name: String, val day: Int) : PlanDialog
}

/**
 * 計画の詳細の画面の中だけの状態（開いているダイアログ・登録のシート・検索窓・「地図で選ぶ」・地図をどこへ寄せるか・シート）。
 * 地図・上のバー・シート・ダイアログのそれぞれから読み書きするので、1 つにまとめて渡す（経路詳細の [com.pathly.presentation.history.TrackDetailScreenState] と同じ形）。
 * 計画の中身は持たない（ViewModel の [PlanEditState]）。
 */
@Stable
internal class PlanDetailScreenState(
  fittedForState: MutableState<String?>,
  fittedLiveState: MutableState<Boolean>,
  initialRegisterDay: Int,
  /** 計画のシート。 */
  val sheetState: FloatingSheetState,
  /** 新しく登録する場所のシート。 */
  val placeSheetState: FloatingSheetState,
  /** 計画のシートの一覧。 */
  val sheetListState: LazyListState,
  val cameraPositionState: CameraPositionState,
  val infoWindow: MapInfoWindowState,
) {
  var dialog by mutableStateOf<PlanDialog?>(null)

  /** 新しく登録する場所（地図のタップ・POI・検索で選んだ施設）。出している間は計画のシートを下げて登録のシートを出す。 */
  var placeSheetTarget by mutableStateOf<PlaceSheetTarget?>(null)

  /** 地図の上の検索窓（記録画面と同じ。施設の登録と地域への移動）を開いているか。 */
  var mapSearchOpen by mutableStateOf(false)

  /** 検索窓を開いたときに地図に映っていた範囲（その中の候補を優先する）。 */
  var mapSearchBias by mutableStateOf<GeoBounds?>(null)

  /** 「地図で選ぶ」の案内の帯を出しているか（地図をタップするか、計画のシートを戻せば消える）。 */
  var pickOnMap by mutableStateOf(false)

  /** 「＋ 足す」の「検索して足す」「地図で選ぶ」で選んだ日。登録のシートを開くときに足す日の初期にし、使ったら消す。 */
  var pendingAddDay by mutableStateOf<Int?>(null)

  /** 登録のシートで足す日。 */
  var registerDay by mutableIntStateOf(initialRegisterDay)

  /** 足した後に、シートを寄せる日（行が増えてから寄せる）。 */
  var scrollToDay by mutableStateOf<Int?>(null)

  /**
   * 押した経路へ地図を寄せる（線を読み終えてから寄せるので、寄せる先の経路の id を持っておく）。
   * 押すたびに寄せ直すよう、押した回数も持つ（同じ経路を続けて押しても寄せる）。
   */
  var focusRequest by mutableStateOf<Pair<Uuid, Int>?>(null)
    private set

  /** 右下の［全体］を押した回数。押すたびに寄せ直す（寄せる先が変わっていなくても）。 */
  var fitRequest by mutableIntStateOf(0)
    private set

  /** 最後に全体へ寄せたときの寄せる先（同じなら寄せ直さない）。画面を作り直しても残す。 */
  var fittedFor by fittedForState

  /** 記録中の経路へ寄せた（開いたとき 1 回だけ）。画面を作り直しても残す。 */
  var fittedLive by fittedLiveState

  /** シートの下端の操作の行の高さ（しまっている間は 0）。スナックバーをその上に出すため。 */
  var actionsBarHeight by mutableStateOf(0.dp)

  var mapLoaded by mutableStateOf(false)

  /** この地図で地域の境界を描けるか。 */
  var boundaryAvailable by mutableStateOf(false)

  /** いま出ているシート（登録のシートか計画のシート）。地図の下の余白はこれに合わせる。 */
  val activeSheet: FloatingSheetState get() = if (placeSheetTarget != null) placeSheetState else sheetState

  /** 「地図で選ぶ」の帯を出す（登録のシートを出している間は出さない）。 */
  val showPickBanner: Boolean get() = pickOnMap && placeSheetTarget == null

  /** 「地図で選ぶ」を始める（[day] に足す。計画のシートを畳んで地図を見せる）。 */
  fun startPickOnMap(day: Int) {
    pendingAddDay = day
    pickOnMap = true
    sheetState.settleTo(SheetDetent.HIDDEN)
  }

  /** 「地図で選ぶ」・検索窓で選んでいた足す日をやめる。 */
  fun stopPicking() {
    pickOnMap = false
    pendingAddDay = null
  }

  /** 「地図で選ぶ」の間の戻る: 選ぶのをやめて計画のシートを戻す。 */
  fun cancelPickOnMap() {
    stopPicking()
    sheetState.settleTo(SheetDetent.PEEK)
  }

  /**
   * 登録のシートを [target] で開く。足す日の初期は「＋ 足す」で選んだ日、無ければ [addDay]。
   * 出ているスナックバー（取り消しは押すまで残る）が登録のボタンに重ならないように [onDismissSnackbar] で閉じる。
   */
  fun openRegister(target: PlaceSheetTarget, addDay: Int, onDismissSnackbar: () -> Unit) {
    registerDay = pendingAddDay ?: addDay
    stopPicking()
    onDismissSnackbar()
    infoWindow.close()
    placeSheetTarget = target
  }

  /** 検索窓を開く（いま映っている範囲の候補を優先する）。 */
  fun openMapSearch(addDay: Int) {
    pendingAddDay = addDay
    mapSearchBias = cameraPositionState.projection?.visibleRegion?.latLngBounds?.toGeoBounds()
    mapSearchOpen = true
  }

  /** 押した経路 [trackId] へ地図を寄せる。 */
  fun focusTrack(trackId: Uuid) {
    focusRequest = trackId to ((focusRequest?.second ?: 0) + 1)
  }

  /** 右下の［全体］: 出ているものが全部入るように寄せ直す。 */
  fun fitAll() {
    fittedFor = null
    fitRequest++
  }

  /** 地図の下の余白（いま出ているシートの高さ）。 */
  val mapBottomPadding: Dp
    @Composable get() = activeSheet.heightOf(activeSheet.detent)
}

@Composable
internal fun rememberPlanDetailScreenState(initialRegisterDay: Int): PlanDetailScreenState {
  // 全体へ寄せた先は、画面を作り直しても（ほかの画面へ進んで戻る）残す。戻るたびに寄せ直さないため。
  val fittedFor = rememberSaveable { mutableStateOf<String?>(null) }
  val fittedLive = rememberSaveable { mutableStateOf(false) }
  val sheetState = rememberFloatingSheetState()
  val placeSheetState = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION)
  val sheetListState = rememberLazyListState()
  val cameraPositionState = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(DefaultMapLocation, 11f) }
  val infoWindow = rememberMapInfoWindowState()
  return remember {
    PlanDetailScreenState(fittedFor, fittedLive, initialRegisterDay, sheetState, placeSheetState, sheetListState, cameraPositionState, infoWindow)
  }
}

/**
 * 計画の日と、実際の経路・立ち寄りの日の対応（→ docs/specs/plans.md の「実際も見る」）。日の色で計画の線と対応させる。
 */
internal class PlanDays(private val plan: PlanView, private val zone: ZoneId = ZoneId.systemDefault()) {
  /** [date] が計画の何日目か（日付の外・日付なしなら null）。 */
  fun dayOfDate(date: LocalDate?): Int? {
    val start = plan.startDate
    return if (start == null || date == null) null else (date.toEpochDay() - start.toEpochDay() + 1).toInt().takeIf { it in 1..plan.dayCount }
  }

  /** 経路が計画の何日目か（始めた日で見る）。 */
  fun dayOfTrack(track: TrackView): Int? = dayOfDate(track.startTime.toInstant().atZone(zone).toLocalDate())

  /** 実際の経路・立ち寄りの色は、その日の色そのもの（計画の線とは線の形で分ける）。日付の外・日付なしは灰青。 */
  fun actualColor(day: Int?): Color = day?.let { planDayColor(it) } ?: PathlyMapColors.PlanActualTrack
}

/**
 * 地図に出すもの（選んだ日だけ、または全部）。実際の経路と立ち寄りは「実際も見る」の間だけ。
 * [lines] は経路の id と、色・線（区間ごとの点）。
 */
internal data class PlanMapShown(
  val items: List<PlanItemView>,
  val lines: List<Pair<Uuid, Pair<Color, List<List<GpsPoint>>>>>,
  val live: TrackView?,
  val stops: List<ActualStop>,
) {
  /** 右下の［全体］を出すか（寄せる先が 1 つでもあれば。場所の行が無くても、経路・立ち寄りがあればそこへ寄せる）。 */
  val hasFitTarget: Boolean
    get() = items.isNotEmpty() || lines.any { (_, line) -> line.second.any { it.isNotEmpty() } } || !live?.smoothedPoints.isNullOrEmpty() || stops.isNotEmpty()

  /** 全体へ寄せる先（計画の場所と、出している実際の経路・立ち寄り）。 */
  fun fitPoints(): List<LatLng> = items.map { LatLng(it.place!!.latitude, it.place.longitude) } +
    lines.flatMap { (_, line) -> line.second.flatten().map { LatLng(it.latitude, it.longitude) } } +
    live?.smoothedPoints.orEmpty().map { LatLng(it.latitude, it.longitude) } +
    stops.map { LatLng(it.stop.place.latitude, it.stop.place.longitude) }
}

/** [day]（null は「すべて」）に地図に出すもの。 */
internal fun planMapShown(
  detail: PlanDetail,
  day: Int?,
  showActualTracks: Boolean,
  actuals: PlanActualsState,
  actualLines: Map<Uuid, List<List<GpsPoint>>>,
  liveTrack: TrackView?,
  actualStops: List<ActualStop>,
  days: PlanDays,
): PlanMapShown {
  val dayDate = day?.let { detail.plan.dateOf(it) }
  val lines = if (showActualTracks) {
    actuals.linked.filter { day == null || days.dayOfTrack(it.track) == day }.mapNotNull { linked ->
      actualLines[linked.track.id]?.let { linked.track.id to (days.actualColor(days.dayOfTrack(linked.track)) to it) }
    }
  } else {
    emptyList()
  }
  return PlanMapShown(
    items = detail.items.filter { it.isPlace && (day == null || it.dayIndex == day) },
    lines = lines,
    live = liveTrack?.takeIf { showActualTracks && (day == null || days.dayOfTrack(it) == day) },
    stops = if (showActualTracks) actualStops.filter { dayDate == null || it.date == dayDate } else emptyList(),
  )
}
