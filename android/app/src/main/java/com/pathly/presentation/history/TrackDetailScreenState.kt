package com.pathly.presentation.history

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.SmoothingParams
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.heightOf
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.presentation.places.PLACE_SHEET_PEEK_FRACTION
import com.pathly.presentation.places.PlaceSheetTarget
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.presentation.stops.StopPlacePickerState
import com.pathly.presentation.stops.picksPlace
import com.pathly.presentation.stops.reassignTarget
import kotlin.uuid.Uuid

/**
 * 経路詳細の画面の中だけの状態（いまどのモードか・何を編集中か・地図をどこへ寄せるか）。
 * 地図・シート・ダイアログのそれぞれから読み書きするので、1 つにまとめて渡す。
 */
@Stable
internal class TrackDetailScreenState(nameEditState: MutableState<String?> = mutableStateOf(null)) {
  /** 通常モードの地図タップで開く統一の「場所シート」（未登録の空き地点/POI＝登録、登録済み＝その場で編集）。 */
  var placeSheetTarget by mutableStateOf<PlaceSheetTarget?>(null)

  // 補正の調整（デバッグビルドのみ）。
  var tuningMode by mutableStateOf(false)
  var tuningParams by mutableStateOf(SmoothingParams())

  /** デバッグビルドのみ: 生 GPS 点の付随情報（provider/各種精度/MSL/extras 等）を確認するダイアログ。 */
  var debugInfoOpen by mutableStateOf(false)

  /** 場所の名前を編集中の立ち寄り。 */
  var editingStop by mutableStateOf<StopView?>(null)

  /** メモ編集中の立ち寄り（stop 単位。名前編集 [editingStop] とは別ダイアログ）。 */
  var editingNoteStop by mutableStateOf<StopView?>(null)

  /** 経路の名前を編集中か（見出しタップ／チップから開く）。 */
  var renamingTrack by mutableStateOf(false)

  /**
   * 名前のダイアログで決めた、まだ保存していない経路の名前（null は保存済みのまま。空は未命名に戻す）。
   * 名前は経路詳細の［保存］で確定する（→ docs/designs/ui-direction.md の「操作の確定のしかた」）。
   * 別の経路を開いて戻る・タブを移って戻るときに消えないよう、保存できる状態に持つ（[rememberTrackDetailScreenState]）。
   */
  var nameEdit by nameEditState

  /** 保存していない名前があればそれ、無ければ保存済みの名前。 */
  fun trackName(track: TrackView): String = nameEdit ?: track.name.orEmpty()

  /** 保存していない名前があるか（［保存］の行を出すか・戻るときに聞くか）。 */
  fun hasNameChange(track: TrackView): Boolean = nameEdit?.let { it.trim() != track.name.orEmpty().trim() } == true

  /** 見出しに出す経路（保存していない名前もすぐ見出しに出す）。 */
  fun displayTrack(track: TrackView): TrackView = if (nameEdit == null) track else track.copy(name = nameEdit?.trim()?.ifEmpty { null })

  /** 名前を書いている最中か（［保存］を「保存中…」にして押せなくする → adr/0066）。 */
  var isSavingName by mutableStateOf(false)
    private set

  /**
   * 決めた名前を [rename] で保存する（→ adr/0066）。書いている間はもう一度書かない。書き終えたら、書けたかを [onDone] に渡す。
   * 決めた名前は、保存した名前が見出しに入ったところで消す（画面側。書いている間も戻る前も、決めた名前を見せ続ける）。
   * 書けなかったら残る（もう一度保存できる）。
   */
  fun saveName(track: TrackView, rename: (name: String, onDone: (saved: Boolean) -> Unit) -> Unit, onDone: (saved: Boolean) -> Unit = {}) {
    if (isSavingName) return
    isSavingName = true
    rename(trackName(track).trim()) { saved ->
      isSavingName = false
      onDone(saved)
    }
  }

  private var durationEditStopState by mutableStateOf<StopView?>(null)

  /** 滞在期間を編集中の立ち寄り。地図を見ながら調整するので、ダイアログではなくシートで出す。 */
  var durationEditStop: StopView?
    get() = durationEditStopState
    set(value) {
      // 対象が変わったら、前の対象で選んでいた区間は捨てる。
      if (value != durationEditStopState) durationRange = null
      durationEditStopState = value
    }

  /** 編集中の滞在区間（到着〜出発の点インデックス）。手動追加と同じく地図に青くハイライトする。 */
  var durationRange by mutableStateOf<Pair<Int, Int>?>(null)

  val durationEditMode: Boolean get() = durationEditStop != null

  /** 地図↔一覧の連動用: 選択中の立ち寄り。地図のピン/一覧の行どちらから選んでも相互に強調・スクロールする。 */
  var highlightedStopId by mutableStateOf<Uuid?>(null)

  /** 複数選択。長押しで選択モードに入り、チェックで選ぶ。 */
  var selectionMode by mutableStateOf(false)
  val selectedStopIds = mutableStateListOf<Uuid>()

  // 地図を寄せる先（nonce で同じ場所の再タップにも反応）。
  var focusTarget by mutableStateOf<LatLng?>(null)
    private set
  var focusNonce by mutableIntStateOf(0)
    private set

  /** 「経路の全体を見る」の合図（押すたびに増やし、地図が経路全体に合わせ直す）。 */
  var fitNonce by mutableIntStateOf(0)
    private set

  /**
   * 手動追加モード。地図の通常タップ（POI はそのままタップ）で地点を指し、最寄り軌跡点から
   * 到着/出発を仮置きしてレンジで微調整する。
   */
  var manualMode by mutableStateOf(false)

  private var manualPickState by mutableStateOf<ManualStopTarget?>(null)

  /** 手動追加で指した地点。null の間は地点を選んでいる。 */
  var manualPick: ManualStopTarget?
    get() = manualPickState
    set(value) {
      // 地点が変わったら、前の地点で選んでいた区間は捨てる。
      if (value == manualPickState) return
      manualRange = null
      manualPickState = value
      // 「今ここ」・場所の選び直しは、場所を選ぶシートの状態を開くたびに作り直す（地図のタップはここに渡す）。
      placePicker = value?.takeIf { it.origin.picksPlace }?.let { StopPlacePickerState(Coordinate(it.latitude, it.longitude)) }
    }

  /** 場所を選ぶシート（「今ここ」・場所の選び直し）の状態。出ている間は地図のタップがシートでの選択になる。 */
  var placePicker by mutableStateOf<StopPlacePickerState?>(null)
    private set

  /** 地図に出す青いピン: 場所を選ぶシートで選んだ場所、無ければ手動追加で指した地点。 */
  val pickTargetLatLng: LatLng?
    get() = placePicker?.pickedCoordinate?.let { LatLng(it.latitude, it.longitude) }
      ?: manualPick?.let { LatLng(it.latitude, it.longitude) }

  /** 手動追加で選んでいる滞在区間（到着〜出発の点インデックス）。地図に青くハイライトする。 */
  var manualRange by mutableStateOf<Pair<Int, Int>?>(null)

  fun focusOn(latLng: LatLng) {
    focusTarget = latLng
    focusNonce++
  }

  /**
   * 立ち寄りへ地図を寄せ、一覧側の強調も合わせる。行タップだけでなく**編集を始めるとき**にも使う。
   * 直す対象が画面の外にあると、地図のハイライトを見ながら期間を調整できないため。
   */
  fun focusOnStop(stop: StopView) {
    highlightedStopId = stop.id
    focusOn(LatLng(stop.place.latitude, stop.place.longitude))
  }

  fun fitTrack() {
    fitNonce++
  }

  /**
   * 手動追加モードで地点を指す（地図もそこへ寄せる）。場所を選ぶシートが出ている間は、指したものをシートで選ぶ
   * （→ docs/specs/map.md の「場所を選んでいる間」）。
   */
  fun pickManual(target: ManualStopTarget) {
    val picker = placePicker
    if (picker != null) picker.pickOnMap(target) else manualPick = target
    focusOn(LatLng(target.latitude, target.longitude))
  }

  /** 確定した立ち寄り [stop] の「場所を選び直す」（誤検知の訂正）。場所を選ぶシートを出し、その場所へ地図を寄せる。 */
  fun reassign(stop: StopView) {
    focusOnStop(stop)
    startManualAt(stop.reassignTarget())
  }

  fun startManual() {
    manualPick = null
    manualMode = true
  }

  /** 地点が決まっている手動追加（「今ここを立ち寄り」）を、地図で指すモードを通らずに始める。 */
  fun startManualAt(target: ManualStopTarget) {
    manualMode = true
    // 地図のタップとしてではなく、指す対象そのものを替える（場所を選ぶシートが出ていても、そのシートで選ばない）。
    manualPick = target
    focusOn(LatLng(target.latitude, target.longitude))
  }

  /**
   * 指した地点の立ち寄りシートをやめる。地図で指して始めたときは地点選択（マップ）に戻すだけ、「今ここ」・場所の選び直しから
   * 始めたときは地点選択を通っていないので手動追加ごと抜ける。
   */
  fun cancelManualPick() {
    if (manualPick?.origin?.picksPlace == true) exitManual() else manualPick = null
  }

  fun exitManual() {
    manualMode = false
    manualPick = null
  }

  fun clearSelection() {
    selectionMode = false
    selectedStopIds.clear()
  }

  /** 下部のスナックバー（立ち寄りの削除・統合の取り消し・保存しました・一時メッセージ・場所の削除の取り消し）。 */
  val snackbarHostState = SnackbarHostState()

  /** 保存していない名前があるまま戻ろうとして、保存するかを聞いているか。 */
  var askingLeave by mutableStateOf(false)

  /** 「保存して戻る」で書いている間。書き終えたら戻るので、その間のバックは受け流す（聞き直さない・先に抜けて書けなくしない）。 */
  var savingToLeave by mutableStateOf(false)

  /**
   * 画面を抜ける戻る（上のバーの ←・システムバック）。名前を書いている間は受け流し、保存していない名前があれば聞く。
   * 名前を書いている間（［保存］でも）に抜けると ViewModel ごと止まり、名前が入らない。
   */
  fun requestBack(track: TrackView, onBack: () -> Unit) {
    when {
      savingToLeave || isSavingName -> Unit
      hasNameChange(track) -> askingLeave = true
      else -> onBack()
    }
  }

  /** 戻るときに聞いて「保存」を選んだとき。書き終えてから戻る。書けなかったら画面に残る（決めた名前は残るので、もう一度保存できる）。 */
  fun saveAndLeave(track: TrackView, rename: (name: String, onDone: (saved: Boolean) -> Unit) -> Unit, onBack: () -> Unit) {
    askingLeave = false
    savingToLeave = true
    saveName(track, rename) { saved ->
      savingToLeave = false
      if (saved) onBack()
    }
  }

  /** 戻るときに聞いて「保存しない」を選んだとき。決めた名前を捨てて戻る。 */
  fun discardAndLeave(onBack: () -> Unit) {
    askingLeave = false
    nameEdit = null
    onBack()
  }
}

/**
 * 経路詳細の 3 つのシートの開き具合。画面の高さが変わると作り直されるので、[TrackDetailScreenState] には持たせず、
 * 画面を組み立てるたびに [rememberTrackDetailSheets] で取る。
 */
@Stable
internal class TrackDetailSheets(
  /**
   * 立ち寄りの一覧（通常モード。地図の上に重ねる自前のシート）。3 段階: 隠す（全画面地図）/ ハーフ（地図＋一覧を同時に）/
   * フル（一覧を大きく、地図は上に少し覗く）。つまみ／上部のドラッグでシートだけを開閉し、一覧は独立してスクロールする。
   */
  val list: FloatingSheetState,
  /** 場所シート。地図の下パディングを合わせて、選んだ地点が裏に来ないようにする。 */
  val place: FloatingSheetState,
  /** 期間の編集のシート。本体シートを畳んでいても開いた状態で出したいので別に持つ。 */
  val duration: FloatingSheetState,
)

@Composable
internal fun rememberTrackDetailSheets(): TrackDetailSheets {
  val place = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION)
  val duration = rememberFloatingSheetState(peekFraction = 0.5f)
  val list = rememberFloatingSheetState(peekFraction = 0.45f, fullFraction = 0.92f)
  return remember(list, place, duration) { TrackDetailSheets(list = list, place = place, duration = duration) }
}

/**
 * フォーカスがピンをシート/オーバーレイの裏に隠さないよう空ける、地図の下端の高さ。
 * 通常モードは現在の段（ハーフ/フル）の高さ分。ドラッグ中の逐次値ではなく確定値を使う。
 */
@Composable
internal fun TrackDetailScreenState.mapBottomPadding(candidateMode: Boolean, candidateOverlayHeight: Dp, sheets: TrackDetailSheets): Dp = when {
  candidateMode -> candidateOverlayHeight

  manualMode && manualPick != null -> sheets.list.heightOf(SheetDetent.PEEK)

  manualMode -> 96.dp

  durationEditMode -> sheets.duration.heightOf(sheets.duration.detent)

  tuningMode -> TUNING_PANEL_HEIGHT

  // 場所シートを開いている間は立ち寄り一覧を引っ込めるので、そちらの高さで空ける。
  placeSheetTarget != null -> sheets.place.heightOf(sheets.place.detent)

  else -> sheets.list.heightOf(sheets.list.detent)
}

@Composable
internal fun rememberTrackDetailScreenState(): TrackDetailScreenState {
  // 決めた名前だけは、画面を作り直しても（ほかの画面へ進んで戻る・タブを移る）残す。聞かずに捨てないため。
  val nameEdit = rememberSaveable { mutableStateOf<String?>(null) }
  return remember { TrackDetailScreenState(nameEdit) }
}
