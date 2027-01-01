package com.pathly.presentation.tracking

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import com.pathly.domain.query.StopView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.shared.GpsPoint
import com.pathly.presentation.common.DefaultMapLocation
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.rememberFixedFloatingSheetState
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.common.rememberMapInfoWindowState
import com.pathly.presentation.common.toGeoBounds
import com.pathly.presentation.places.PLACE_SHEET_PEEK_FRACTION
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.places.rememberPlaceSheetTarget
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.StopPlacePickerState
import com.pathly.presentation.stops.picksPlace
import com.pathly.presentation.stops.reassignTarget
import kotlin.uuid.Uuid

/**
 * 記録画面の中だけの状態（開いているシート・ダイアログ・地図で指すモード・検索窓・シートのタブと高さ・地図をどこへ寄せるか）。
 * 地図・上の区画・シート・ダイアログのそれぞれから読み書きするので、1 つにまとめて渡す（計画の詳細の
 * [com.pathly.presentation.plans.PlanDetailScreenState] と同じ形）。記録の中身は持たない（ViewModel とホルダー）。
 *
 * @param trackPoints 記録中の経路の今の点（滞在区間を選ぶシートを開いた時点の点で固定するため、開くときに読む）。
 */
@Stable
internal class TrackingScreenState(
  private val trackPoints: State<List<GpsPoint>>,
  sheetTabState: MutableState<TrackingSheetTab>,
  lastIsTrackingState: MutableState<Boolean>,
  placeSheetTargetState: MutableState<PlaceSheetTarget?>,
  /** 場所シート（登録・編集）。 */
  val placeSheetState: FloatingSheetState,
  /** 立ち寄りを足すシート。 */
  val manualSheetState: FloatingSheetState,
  /** 滞在時間の編集のシート。 */
  val durationSheetState: FloatingSheetState,
  /** 地図のカメラ。「履歴」のタブを開いたときに、そのとき映っている範囲を読むため画面で持つ。 */
  val cameraPositionState: CameraPositionState,
  /** マーカーの吹き出し。シートと同時に出るので、シート側から一緒に閉じられるよう画面で持つ。 */
  val infoWindow: MapInfoWindowState,
) {
  /** 地図の1点タップで開く統一の「場所シート」（未登録の空き地点/未登録POI/登録済みの場所）。 */
  var placeSheetTarget by placeSheetTargetState

  /** 停止の誤爆防止（記録中の停止だけ確認を挟む）。 */
  var showStopConfirm by mutableStateOf(false)

  private var manualTargetState by mutableStateOf<ManualStopTarget?>(null)

  /**
   * 手動で立ち寄りを追加する対象。起点（POI/空き地点/今ここ/登録済み）ごとに出す内容が変わる。
   * 変えると、選んでいる区間を下ろし、軌跡の点をその時点の点で固め直す。
   */
  var manualTarget: ManualStopTarget?
    get() = manualTargetState
    set(value) {
      if (value == manualTargetState) return
      manualTargetState = value
      manualRange = null
      manualPoints = trackPoints.value
      // 「今ここ」・場所の選び直しは、場所を選ぶシートの状態を開くたびに作り直す（地図のタップはここに渡す）。
      placePicker = value?.takeIf { it.origin.picksPlace }?.let { StopPlacePickerState(Coordinate(it.latitude, it.longitude)) }
    }

  /** 場所を選ぶシート（「今ここ」・場所の選び直し）の状態。出ている間は地図のタップがシートでの選択になる。 */
  var placePicker by mutableStateOf<StopPlacePickerState?>(null)
    private set

  /** 地図に出す青いピン: 場所を選ぶシートで選んだ場所、無ければ手動追加で指した地点。 */
  val pickTargetLatLng: LatLng?
    get() = placePicker?.pickedCoordinate?.let { LatLng(it.latitude, it.longitude) }
      ?: manualTarget?.let { LatLng(it.latitude, it.longitude) }

  /** 手動追加で選んでいる滞在区間（到着〜出発の点インデックス）。地図に青くハイライトする。 */
  var manualRange by mutableStateOf<Pair<Int, Int>?>(null)

  /**
   * 滞在区間を選ぶ軌跡の点（手動追加）。記録中は点が増え続けるので、シートを開いた時点の点で固定する
   * （そのまま渡すと、位置の更新のたびに選んでいた区間が初めの位置へ戻る）。
   */
  var manualPoints by mutableStateOf(trackPoints.value)
    private set

  // 記録のシートの立ち寄りの行から開く編集（経路詳細と同じ）: 場所の名前・訪問のメモ・滞在時間・経路の名前。
  var editingStop by mutableStateOf<StopView?>(null)
  var editingNoteStop by mutableStateOf<StopView?>(null)

  private var durationEditStopState by mutableStateOf<StopView?>(null)

  /** 滞在時間を直している立ち寄り。変えると、選んでいる区間を下ろし、軌跡の点を固め直す。 */
  var durationEditStop: StopView?
    get() = durationEditStopState
    set(value) {
      if (value == durationEditStopState) return
      durationEditStopState = value
      durationRange = null
      durationPoints = trackPoints.value
    }

  /** 滞在時間の編集で選んでいる区間（到着〜出発の点インデックス）。地図に青くハイライトする。 */
  var durationRange by mutableStateOf<Pair<Int, Int>?>(null)

  /** 滞在時間の編集の軌跡の点（開いた時点の点で固定する。[manualPoints] と同じ）。 */
  var durationPoints by mutableStateOf(trackPoints.value)
    private set

  var renamingTrack by mutableStateOf(false)

  /** 「立ち寄りを追加」モード（記録中のみ）。ONの間は地図タップ＝立ち寄り追加、OFF＝場所登録。 */
  var manualMode by mutableStateOf(false)

  /** 地図の上の検索窓（施設の登録と地域への移動を 1 つの窓で）を開いているか。 */
  var mapSearchOpen by mutableStateOf(false)

  /** 検索窓を開いたときに地図に映っていた範囲。候補はこの中を優先する（範囲の外も出る）。 */
  var mapSearchBias by mutableStateOf<GeoBounds?>(null)
    private set

  /** 下のシートのタブ（記録・履歴・計画）。記録を始めた・止めたときは記録のタブに戻す。 */
  var sheetTab by sheetTabState

  /** 前の合成のときに記録中だったか（記録を始めた・止めたのに気づくため。画面を作り直しても残す）。 */
  var lastIsTracking by lastIsTrackingState

  /**
   * タブを行き来している間は、シートを前のタブの高さより下げない（タブの行が動かず、続けて押せるように）。
   * 地図を触った（動かした・押した）とき・下へ引いた／▼ を押したとき・畳んだとき・記録を始めた／止めたときに、そのタブの本来の高さに戻す。
   */
  var sheetHeightFloor by mutableStateOf(0.dp)

  /**
   * 記録の状態（記録中/停止中）ごとの記録のシートの最後の段。最初の立ち寄り・やることの帯で高さが変わって作り直しても、同じ記録の
   * あいだは畳んだまま・広げたままにする（勝手に開いたり縮んだりしない）。記録を始めた・止めたときはハーフで開く。
   */
  var recordSheetDetent by mutableStateOf<Pair<Boolean, SheetDetent>?>(null)

  /** 停止中に現在地を取りに行っている間（上の下に出す）。 */
  var isLocating by mutableStateOf(false)

  /** 地図を寄せる範囲（一覧の「この経路の全体を見る」・地域へ移動）。同じ範囲でも効くよう nonce で送る。 */
  var fitBounds by mutableStateOf<LatLngBounds?>(null)
    private set
  var fitNonce by mutableIntStateOf(0)
    private set

  /** 地図で選んだ地点。可視領域へ寄せる合図（同じ地点を選び直しても効くよう nonce で送る）。 */
  var focusTarget by mutableStateOf<LatLng?>(null)
    private set
  var focusNonce by mutableIntStateOf(0)
    private set

  fun fitTo(bounds: LatLngBounds) {
    fitBounds = bounds
    fitNonce++
  }

  fun focusOn(latLng: LatLng) {
    focusTarget = latLng
    focusNonce++
  }

  /** 一覧で強調している立ち寄り（地図のピン・一覧の行のどちらから選んでも）。 */
  var highlightedStopId by mutableStateOf<Uuid?>(null)
    private set

  /** 一覧で見える位置へ送る立ち寄り。送ったら [onStopListScrolled] で下ろす（一覧が出ていなければ、次に出たときに送る）。 */
  var scrollToStopId by mutableStateOf<Uuid?>(null)
    private set

  /** 地図のピンから立ち寄りを選ぶ: 一覧の行を強調して見える位置へ送る。シートは開かない・タブも替えない。 */
  fun highlightStop(stop: StopView) {
    highlightedStopId = stop.id
    scrollToStopId = stop.id
  }

  /** 一覧の行から立ち寄りを選ぶ: 行を強調し、地図を寄せる（行は見えているので一覧は送らない）。 */
  fun focusOnRow(stop: StopView) {
    highlightedStopId = stop.id
    focusOn(stop)
  }

  fun onStopListScrolled(stopId: Uuid) {
    if (scrollToStopId == stopId) scrollToStopId = null
  }

  /** 地図の吹き出しから場所を選び直せるか。立ち寄りを足している・場所を選んでいる・滞在時間を直している間は出さない。 */
  val canReassignFromMap: Boolean
    get() = !manualMode && manualTarget == null && durationEditStop == null

  /** 確定した立ち寄り [stop] の「場所を選び直す」（誤検知の訂正）。場所を選ぶシートを出し、その場所へ地図を寄せる。 */
  fun reassign(stop: StopView) {
    // 検索窓を開いたまま吹き出しを押しても、シートと重ねない。
    mapSearchOpen = false
    manualTarget = stop.reassignTarget()
    focusOn(stop)
  }

  /** 「このエリアで探す」: いま地図に映っている範囲と中心で、場所を選ぶシートの候補を引き直す。 */
  fun searchPickerArea() {
    val picker = placePicker ?: return
    val area = visibleGeoBounds() ?: return
    val center = cameraPositionState.position.target
    picker.searchArea(area, Coordinate(center.latitude, center.longitude))
  }

  /** [stop] の場所へ地図を寄せる。 */
  fun focusOn(stop: StopView) {
    focusOn(LatLng(stop.place.latitude, stop.place.longitude))
  }

  /** 地図の上の検索窓を開く（いま映っている範囲の候補を優先する）。 */
  fun openMapSearch() {
    mapSearchBias = visibleGeoBounds()
    mapSearchOpen = true
  }

  /** いま地図に映っている範囲（地図の準備前は null）。 */
  fun visibleGeoBounds(): GeoBounds? = cameraPositionState.projection?.visibleRegion?.latLngBounds?.toGeoBounds()

  /** 記録を始めた・止めたとき: 記録のタブに戻し、本来の高さにする。記録中の経路の立ち寄りを直すものは閉じる。 */
  fun onTrackingChanged(isTracking: Boolean) {
    if (lastIsTracking != isTracking) {
      lastIsTracking = isTracking
      sheetTab = TrackingSheetTab.RECORD
      sheetHeightFloor = 0.dp
    }
    if (!isTracking) {
      // 記録が止まったら手動追加モードは自動で抜ける（立ち寄りを足すトラックが無い）。
      manualMode = false
      // 記録中の経路の立ち寄りの編集はやめる（記録のシートが停止中に変わる）。立ち寄りを足す・場所を選ぶシートも閉じる
      // （足す先・付け替える先の記録中の経路が無くなる）。
      manualTarget = null
      durationEditStop = null
      highlightedStopId = null
      scrollToStopId = null
      editingStop = null
      editingNoteStop = null
      renamingTrack = false
    }
  }

  /**
   * タブを替える。記録のタブを離れたら「地図で指して追加」のモードは抜ける。[currentHeight] は今のシートの高さ
   * （タブを行き来する間は、この高さより下げない）。
   */
  fun selectSheetTab(tab: TrackingSheetTab, currentHeight: Dp) {
    if (tab != TrackingSheetTab.RECORD) manualMode = false
    if (tab != sheetTab) sheetHeightFloor = currentHeight
    sheetTab = tab
  }

  /**
   * 地図のタップ。検索窓を開いている間は、窓を閉じるだけ（地図を見たくてタップしたとみなす）。
   * 手動追加モード（記録中のみ）なら [manual] を立ち寄りを足す地点にして寄せる。それ以外は [onNormal]
   * （[focusInNormal] なら、その地点へも寄せる）。
   */
  fun onMapTap(isTracking: Boolean, manual: ManualStopTarget, focusInNormal: Boolean = true, onNormal: () -> Unit) {
    // 地図を使い始めたので、タブを行き来する間だけ上げていたシートは本来の高さに戻す。
    sheetHeightFloor = 0.dp
    if (mapSearchOpen) {
      mapSearchOpen = false
      return
    }
    // 場所を選ぶシートが出ている間は、タップしたものをシートで選ぶ（場所シートは開かない → docs/specs/map.md の「場所を選んでいる間」）。
    placePicker?.let { picker ->
      picker.pickOnMap(manual)
      focusOn(LatLng(manual.latitude, manual.longitude))
      return
    }
    val adding = isTracking && manualMode
    if (adding) manualTarget = manual else onNormal()
    if (adding || focusInNormal) focusOn(LatLng(manual.latitude, manual.longitude))
  }

  /** 登録済みの場所 [placeId] に立ち寄りを足す（場所シートの「立ち寄りに追加」）。 */
  fun addStopAt(latitude: Double, longitude: Double, placeId: Uuid, name: String) {
    manualTarget = ManualStopTarget(latitude, longitude, ManualStopOrigin.ExistingPlace(placeId, name))
  }

  /** 手動追加・滞在時間の編集で選んでいる滞在区間の点（地図に青くハイライトする）。 */
  val highlightedRange: List<GpsPoint>
    get() {
      val (pts, range) = when {
        manualTarget != null -> manualPoints to manualRange
        durationEditStop != null -> durationPoints to durationRange
        else -> return emptyList()
      }
      val (start, end) = range ?: return emptyList()
      return if (pts.size >= 2) pts.subList(start, (end + 1).coerceAtMost(pts.size)) else emptyList()
    }
}

@Composable
internal fun rememberTrackingScreenState(trackPoints: List<GpsPoint>, isTracking: Boolean): TrackingScreenState {
  val points = rememberUpdatedState(trackPoints)
  val sheetTab = rememberSaveable { mutableStateOf(TrackingSheetTab.RECORD) }
  val lastIsTracking = rememberSaveable { mutableStateOf(isTracking) }
  val placeSheetTarget = rememberPlaceSheetTarget()
  // シートの開き具合。地図の下パディングを合わせて、選んだ地点がシートの裏に来ないようにする。
  val placeSheetState = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION)
  val manualSheetState = rememberFloatingSheetState(peekFraction = 0.5f)
  val durationSheetState = rememberFloatingSheetState(peekFraction = 0.5f)
  val cameraPositionState = rememberCameraPositionState {
    position = CameraPosition.fromLatLngZoom(DefaultMapLocation, 15f)
  }
  val infoWindow = rememberMapInfoWindowState()
  return remember {
    TrackingScreenState(
      points,
      sheetTab,
      lastIsTracking,
      placeSheetTarget,
      placeSheetState,
      manualSheetState,
      durationSheetState,
      cameraPositionState,
      infoWindow,
    )
  }
}

/**
 * 下の記録のシート（記録・履歴・計画のタブ）の高さと段。高さがタブ・記録中と停止中で違うので、切り替わると作り直す
 * （記録を始めたらシートが開く）。記録中は、立ち寄りがあればハーフで新しい 2〜3 件ほどが見える高さにし、上へ引くと一覧が広がる（停止中は広げない）。
 *
 * @property naturalHeight そのタブの本来の高さ。
 * @property height いまの高さ（タブを行き来する間は前のタブの高さより下げない）。
 */
internal class RecordSheetLayout(
  val sheetState: FloatingSheetState,
  val naturalHeight: Dp,
  val height: Dp,
) {
  /** 前のタブの高さのまま上げているか（下へ引く・▼ で本来の高さに縮める）。 */
  val raised: Boolean get() = height > naturalHeight
}

/**
 * [RecordSheetLayout] を作る。[todoCount] は出ているときだけの「やること」の帯の数（その分だけハーフを高くし、立ち寄りの行を押し出さない）。
 */
@Composable
internal fun rememberRecordSheetLayout(
  screen: TrackingScreenState,
  isTracking: Boolean,
  hasRecordingStops: Boolean,
  todoCount: Int,
): RecordSheetLayout {
  val naturalHeight = trackingSheetHeight(screen.sheetTab, isTracking, hasRecordingStops, todoCount)
  val height = maxOf(naturalHeight, screen.sheetHeightFloor)
  val sheetState = rememberFixedFloatingSheetState(
    initialDetent = screen.recordSheetDetent?.takeIf { it.first == isTracking }?.second ?: SheetDetent.PEEK,
    height = height,
    fullFraction = trackingSheetFullFraction(screen.sheetTab, isTracking, hasRecordingStops),
  )
  LaunchedEffect(sheetState, isTracking) {
    snapshotFlow { sheetState.detent }.collect { detent ->
      screen.recordSheetDetent = isTracking to detent
      if (detent == SheetDetent.HIDDEN) screen.sheetHeightFloor = 0.dp
    }
  }
  return RecordSheetLayout(sheetState, naturalHeight, height)
}

/** いま地図の下に出ているシート（地図の下の余白・右下の操作の位置を合わせる）。 */
internal fun TrackingScreenState.activeSheet(record: RecordSheetLayout, showRecordSheet: Boolean): FloatingSheetState? = when {
  manualTarget != null -> manualSheetState
  durationEditStop != null -> durationSheetState
  placeSheetTarget != null -> placeSheetState
  showRecordSheet -> record.sheetState
  else -> null
}
