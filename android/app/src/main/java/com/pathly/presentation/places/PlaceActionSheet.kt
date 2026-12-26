package com.pathly.presentation.places

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.PointOfInterest
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.place.toPickedFacility
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.presentation.common.FloatingSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.SheetDetent
import com.pathly.presentation.common.SheetFormLayout
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.common.displayName
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.ui.theme.PathlySpacing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.uuid.Uuid

/**
 * 地図の上に出す**統一の「場所シート」**。対象（未登録の空き地点 / 未登録 POI / 検索で選んだ施設 /
 * 登録済みの場所）に応じて中身と操作を出し分ける。本体は追加・検索・編集と同じ [PlaceFormBody] を
 * 共有する。詳細は docs/designs/map-tap-behavior.md を参照。
 */
sealed interface PlaceSheetTarget {
  /** 施設ではない任意の地点。 */
  data class NewPoint(val latLng: LatLng) : PlaceSheetTarget

  /** 未登録の施設(POI)。 */
  data class NewPoi(val poi: PointOfInterest) : PlaceSheetTarget

  /** キーワード検索で選んだ施設。詳細（カテゴリ・住所）は取得済みなので引き直さない。 */
  data class NewSearchResult(val result: PlaceSearchResult) : PlaceSheetTarget

  /** 登録済みの場所（その場で編集する）。 */
  data class Existing(
    val placeId: Uuid,
    // 開いてすぐ「Google の施設を選び直す」を出す（同じ施設の確認待ちで「別の施設を選び直す」を選んだとき → adr/0037）。
    val openLinkPicker: Boolean = false,
  ) : PlaceSheetTarget
}

/**
 * 場所のシートの対象。登録済みの場所のシートは、経路・計画の詳細を上に開いて戻ったときも同じシートを出す（保存していない変更も残る
 * → docs/specs/places.md の「編集して保存する」）。登録のシートは覚えない（入力は残らないので、空のシートを出し直さない）。
 */
@Composable
internal fun rememberPlaceSheetTarget(): MutableState<PlaceSheetTarget?> = rememberSaveable(stateSaver = PlaceSheetTargetSaver) { mutableStateOf(null) }

private val PlaceSheetTargetSaver = Saver<PlaceSheetTarget?, String>(
  save = { (it as? PlaceSheetTarget.Existing)?.placeId?.toString() },
  restore = { saved -> Uuid.parseOrNull(saved)?.let { PlaceSheetTarget.Existing(it) } },
)

/**
 * シートの対象の地点。シートを開いたら地図をここへアニメーションで寄せる（シートの裏に隠れないように。
 * 記録画面・計画の詳細と同じ → docs/specs/map.md）。登録済みの場所は [existingLatLng] で引く。
 */
internal fun PlaceSheetTarget.latLng(existingLatLng: (placeId: Uuid) -> LatLng?): LatLng? = when (this) {
  is PlaceSheetTarget.NewPoint -> latLng
  is PlaceSheetTarget.NewPoi -> poi.latLng
  is PlaceSheetTarget.NewSearchResult -> LatLng(result.latitude, result.longitude)
  is PlaceSheetTarget.Existing -> existingLatLng(placeId)
}

/**
 * 登録のシートを計画の詳細から開いたときの違い（→ docs/specs/plans.md の「登録のシート（計画から開いたとき）」）。
 * 場所タブ・記録画面・経路詳細では渡さない（null）。
 */
internal class PlaceRegisterOptions(
  /** 行きたいを初めから入れておく（行きたくて計画に入れることが多いため）。 */
  val initialWishlist: Boolean,
  /** 登録のボタンの文言（「登録して 2日目に足す」）。 */
  val registerLabel: String,
  /**
   * 施設が登録済みのときのボタンの文言（「2日目に足す」）。押すと新しい場所は作らず、その場所を足す。
   * null なら登録済みの施設は押せない（場所タブ・記録画面などと同じ）。
   */
  val addExistingLabel: String? = null,
  /** 見出しの下に足す欄（計画の「足す日」）。 */
  val belowHeading: (@Composable () -> Unit)? = null,
  /** [belowHeading] の高さ。登録のシートのハーフの最低の高さに足す（メモの欄まで見えるように）。 */
  val belowHeadingHeight: Dp = 0.dp,
  /** 登録のボタンを押した（登録を頼む前に呼ぶ。計画はここで足す日を決める）。 */
  val onRegister: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaceActionSheet(
  target: PlaceSheetTarget,
  onDismiss: () -> Unit,
  onFetchPoiDetails: suspend (lookupId: String) -> PlaceSearchResult?,
  // 新規登録（空き地点/POI/検索結果）を確定する。近接確認（表示ON=新規/OFF=確認）は呼び出し側に委ねる。
  onRegisterNew: (lat: Double, lng: Double, name: String?, wishlist: Boolean, priority: Priority, visited: Boolean, memo: String?, facility: PickedFacility?) -> Unit,
  // 登録済みの場所の編集の「この場所を含むお出掛け」の行から、その経路の詳細を開く。渡し忘れると押しても何も起きないので、既定値は置かない。
  onOpenTrack: (trackId: Uuid) -> Unit,
  modifier: Modifier = Modifier,
  // 施設（POI・検索結果）を既に持っている場所。あれば登録のシートでなくその場所の編集を開く（下の Existing 用の引数を使う）。
  onFindRegistered: suspend (PickedFacility) -> SameFacilityPlace? = { null },
  // 以下は [PlaceSheetTarget.Existing] を渡す画面だけが必要（新規登録専用の画面は既定のままでよい）。
  // 編集中に保存しても最新値を保てるよう、単一 place はリアクティブに購読する。
  onObservePlace: (placeId: Uuid) -> Flow<PlaceListItem?> = { emptyFlow() },
  // 一覧は 3 つとも揃うまで本文を出さないので、既定も空の一覧を流す（何も流さないと待ち続ける）。
  onObserveVisits: (placeId: Uuid) -> Flow<List<PlaceVisit>> = { flowOf(emptyList()) },
  onObserveWishHistory: (placeId: Uuid) -> Flow<List<WishHistoryEntry>> = { flowOf(emptyList()) },
  onObservePlans: (placeId: Uuid) -> Flow<List<PlanUsingPlace>> = { flowOf(emptyList()) },
  onSaveExisting: (item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) -> Unit = { _, _, onDone -> onDone(PlaceSaveOutcome.Saved) },
  onDeletePlace: (placeId: Uuid) -> Unit = {},
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit = { _, _ -> },
  // 登録済みの場所の編集から、ほかの画面（経路・計画の詳細）を上に開く直前に呼ぶ。
  onBeforeOpenOther: (placeId: Uuid) -> Unit = {},
  onFetchNearbyPois: suspend (lat: Double, lng: Double) -> List<PlaceSearchResult> = { _, _ -> emptyList() },
  onSearchPredictions: suspend (query: String) -> List<PlacePrediction> = { emptyList() },
  onFetchPrediction: suspend (placeId: String) -> PlaceSearchResult? = { null },
  // 既存 place に「立ち寄りに追加」（記録中のみ）。null なら出さない。
  onAddStop: ((item: PlaceListItem) -> Unit)? = null,
  // 既存 place の同じ施設の確認待ちへの答え（→ adr/0037）。null なら確認待ちを出さない。
  mergeActions: PlaceMergeActions? = null,
  // 地図を見ながら操作できるよう、スクリムを持たない自前のシートで出す。
  // ModalBottomSheet はスクリムがタップを吸うため、色を透明にしても地図を動かせず、
  // 触ると閉じてしまう。ここでは地図のパン・ズーム・タップをそのまま生かす（ADR-0010）。
  // シートの下に隠れる地点があると困る画面（対象を地図で示す画面）は、地図の下パディングを
  // 合わせるためにここへ自分で作った state を渡す。
  sheetState: FloatingSheetState = rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION),
  // 計画の詳細から登録するときの違い（null は場所タブ・記録画面などのふつうの登録）。
  registerOptions: PlaceRegisterOptions? = null,
  // 登録済みの場所の編集で保存していない変更・登録のシートの入力があるまま閉じるときに聞く（[PlaceEditHost] が持つ）。
  // null なら聞かない。聞く場合の [onDismiss] は聞いてから閉じ、[closeNow] は聞かずに閉じる。
  unsaved: PlaceUnsavedChanges? = null,
  closeNow: () -> Unit = onDismiss,
) {
  // 非モーダルなのでバックは自分で受ける（モーダルのときは自動で閉じていた）。
  BackHandler { onDismiss() }

  // 施設（POI・検索結果）が登録済みなら、登録のシートでなくその場所の編集を開く（同じ施設は 2 つ作らない → adr/0025）。
  // 計画から開いたときだけは登録のシートのまま、その場所を足す（[PlaceRegisterOptions.addExistingLabel]）。
  val facility = when (target) {
    // 地図のアイコンの ID は、検索の結果の ID とは別のもの（→ adr/0083）。
    is PlaceSheetTarget.NewPoi -> PickedFacility.OnMap(target.poi.placeId, target.poi.displayName)

    is PlaceSheetTarget.NewSearchResult -> target.result.toPickedFacility()

    else -> null
  }
  // 施設ごとに作り直す（登録済みの施設の次に空き地点を押したとき、前の場所の編集が残らない）。produceState は対象が替わっても前の値が残る。
  // key(facility) で囲むと、施設から開いて場所として戻ったとき（→ [onBeforeOpenOther]）に、下の編集の入力とスクロールの位置が戻らない。
  var lookup by remember(facility) {
    mutableStateOf<RegisteredLookup>(if (facility == null) RegisteredLookup.NotRegistered else RegisteredLookup.Checking)
  }
  LaunchedEffect(facility) {
    if (facility != null) {
      // 引けなかったら登録のシートを出す（登録しても同じ施設の場所は作られない → adr/0025）。
      val found = runCatching { onFindRegistered(facility) }.getOrNull()
      lookup = found?.let { RegisteredLookup.Registered(it) } ?: RegisteredLookup.NotRegistered
    }
  }
  val registered = (lookup as? RegisteredLookup.Registered)?.place
  val editExisting = registered?.takeIf { registerOptions?.addExistingLabel == null }

  // 登録のシートだけ、ハーフをメモの欄まで見える高さ以上にする（横向き・文字が大きい設定では 4 割に収まらない）。
  // 場所詳細などと同じ state を使い回すので、登録でなくなったら・閉じたら元の高さに戻す。
  // 下の開き直しより先に置く（開き直す先のハーフを先に決める）。
  val isNew = target !is PlaceSheetTarget.Existing && editExisting == null
  // 計画から開くと行きたいが初めから入っていて優先度の行が出るので、その分も足す。
  val registerExtra = (registerOptions?.belowHeadingHeight ?: 0.dp) +
    (if (registerOptions?.initialWishlist == true) PRIORITY_ROW_HEIGHT else 0.dp)
  val registerPeekPx = rememberRegisterSheetMinPeekPx(registerExtra)
  DisposableEffect(sheetState, isNew, registerPeekPx) {
    sheetState.raisePeekTo(if (isNew) registerPeekPx else null)
    onDispose { sheetState.raisePeekTo(null) }
  }

  // 別の地点をタップし直したら、畳んでいても開き直す（変化が見えないと操作を見失う）。
  LaunchedEffect(target) { sheetState.settleTo(SheetDetent.PEEK) }

  // 畳んでいる間は地図が全面に見える。入力内容は保持したままなので、ここから戻せる。
  // 本文はシートの中でスクロールし、登録・保存は下端に固定する（各編集部の SheetFormLayout）。
  FloatingSheet(state = sheetState, modifier = modifier, restoreLabel = "▲ 入力に戻る") {
    // 編集する場所（登録済みの場所を押した・登録済みの施設を選んだ）と、施設の選び直しを開いておくか。
    val existing = when {
      target is PlaceSheetTarget.Existing -> target.placeId to target.openLinkPicker
      editExisting != null -> editExisting.placeId to false
      else -> null
    }
    when {
      // 場所ごとに作り直す（シートを出したまま別の場所に替えたら、先頭から始める。前の場所の値も残さない）。
      existing != null -> key(existing.first) {
        ExistingPlaceEditor(
          placeId = existing.first,
          onObservePlace = onObservePlace,
          onObserveVisits = onObserveVisits,
          onObserveWishHistory = onObserveWishHistory,
          onObservePlans = onObservePlans,
          onSaveExisting = onSaveExisting,
          onDeletePlace = onDeletePlace,
          onOpenTrack = { trackId ->
            onBeforeOpenOther(existing.first)
            onOpenTrack(trackId)
          },
          onOpenPlan = { planId, draftId ->
            onBeforeOpenOther(existing.first)
            onOpenPlan(planId, draftId)
          },
          onFetchNearbyPois = onFetchNearbyPois,
          onSearchPredictions = onSearchPredictions,
          onFetchPrediction = onFetchPrediction,
          onAddStop = onAddStop,
          mergeActions = mergeActions,
          openLinkPicker = existing.second,
          onDismiss = onDismiss,
          closeNow = closeNow,
          unsaved = unsaved,
        )
      }

      // 登録済みかを引いている間（地図のアイコンを初めて押したときは通信を待つ。一度押した施設はすぐ終わる）。
      // 登録のシートを出してから入れ替えないように待つ。
      lookup == RegisteredLookup.Checking -> Box(
        modifier = Modifier.fillMaxWidth().padding(PathlySpacing.xxl),
        contentAlignment = Alignment.Center,
      ) { CircularProgressIndicator() }

      target is PlaceSheetTarget.NewPoint -> NewPlaceEditor(
        latLng = target.latLng,
        facility = null,
        knownDetails = null,
        registered = null,
        onFetchPoiDetails = onFetchPoiDetails,
        onRegisterNew = onRegisterNew,
        onDismiss = onDismiss,
        closeNow = closeNow,
        unsaved = unsaved,
        options = registerOptions,
      )

      target is PlaceSheetTarget.NewPoi -> NewPlaceEditor(
        latLng = target.poi.latLng,
        facility = facility,
        knownDetails = null,
        registered = registered,
        onFetchPoiDetails = onFetchPoiDetails,
        onRegisterNew = onRegisterNew,
        onDismiss = onDismiss,
        closeNow = closeNow,
        unsaved = unsaved,
        options = registerOptions,
      )

      target is PlaceSheetTarget.NewSearchResult -> NewPlaceEditor(
        latLng = LatLng(target.result.latitude, target.result.longitude),
        facility = facility,
        knownDetails = target.result,
        registered = registered,
        onFetchPoiDetails = onFetchPoiDetails,
        onRegisterNew = onRegisterNew,
        onDismiss = onDismiss,
        closeNow = closeNow,
        unsaved = unsaved,
        options = registerOptions,
      )
    }
  }
}

/**
 * 場所のシート（場所詳細・地図をタップして出る場所シート・登録のシート）のハーフの高さ（画面に対する割合）。
 * どの画面から出しても同じ高さにし、地図で場所の周りを見られるよう低めにする（中身はスクロールとフルで見る）。
 * 登録のシートだけは [rememberRegisterSheetMinPeekPx] より低くしない。
 */
internal const val PLACE_SHEET_PEEK_FRACTION = 0.4f

/**
 * 登録のシートのハーフの最低の高さ（px）。つまみ・見出し・行きたい／訪問済み・メモの欄・登録のボタンまでが入る高さ。
 * 縦向きのふつうの画面では 4 割（[PLACE_SHEET_PEEK_FRACTION]）の方が高く、効くのは横向き・背の低い画面・文字が大きい
 * 設定のとき。登録は入れるものが多く、メモの欄に気づけないと困るので、地図の見える広さよりこちらを優先する
 * （フルより高くはならない）。
 *
 * 文字の大きさの設定で伸びるのは字の行だけなので、余白（dp）と字の行の高さ（sp）を分けて足す。sp は文字の設定で伸びるが、
 * 大きな字ほど伸び方が小さい（Android の非線形の拡大）ので、全体を倍率で掛けると高くしすぎる。
 */
@Composable
private fun rememberRegisterSheetMinPeekPx(extra: Dp): Float {
  val density = LocalDensity.current
  val typography = MaterialTheme.typography
  return remember(density, typography, extra) {
    with(density) {
      // 見出し・行きたい／訪問済み・メモの欄の字・登録のボタン、の 4 行。
      val textLines = listOf(
        typography.titleMedium.lineHeight,
        typography.labelLarge.lineHeight,
        typography.bodyLarge.lineHeight,
        typography.labelLarge.lineHeight,
      )
      (REGISTER_SHEET_MIN_PEEK_SPACING + extra).toPx() + textLines.sumOf { it.toPx().toDouble() }.toFloat()
    }
  }
}

/** 優先度の行（星の 48dp と上の間）。行きたいが入っているときだけ出る。 */
private val PRIORITY_ROW_HEIGHT = 56.dp

/**
 * 登録のシートのハーフのうち、字の行でない部分（つまみの行・見出しの行の 48dp との差・ボタンや欄の枠と余白・登録の行の余白）。
 * エミュレータの実測から。
 */
private val REGISTER_SHEET_MIN_PEEK_SPACING = 236.dp

/**
 * 未登録の地点/施設を場所として登録する編集部。施設（POI・検索結果）なら Google 情報
 * （カテゴリ/住所）をプレビューする。[knownDetails] があれば取得済みとしてそれを使い、
 * 無ければ [facility] から引く。[registered] は施設を持つ場所が既にあるとき（計画から開いたときだけ来る）で、
 * 登録のボタンはその場所を足すボタン（[PlaceRegisterOptions.addExistingLabel]）になる。
 */
@Composable
private fun ColumnScope.NewPlaceEditor(
  latLng: LatLng,
  facility: PickedFacility?,
  knownDetails: PlaceSearchResult?,
  registered: SameFacilityPlace?,
  onFetchPoiDetails: suspend (lookupId: String) -> PlaceSearchResult?,
  onRegisterNew: (lat: Double, lng: Double, name: String?, wishlist: Boolean, priority: Priority, visited: Boolean, memo: String?, facility: PickedFacility?) -> Unit,
  onDismiss: () -> Unit,
  closeNow: () -> Unit,
  unsaved: PlaceUnsavedChanges?,
  options: PlaceRegisterOptions?,
) {
  val initialName = facility?.name
  // 名前欄は「自分で付けた名前」専用なので、施設名を初期値には入れない（薄字の候補として見せる）。
  // 入っているかどうかで「自分で付けたのか、Google の名前なのか」が一目で分かる。
  var name by remember(latLng, facility) { mutableStateOf("") }
  var memo by remember(latLng, facility) { mutableStateOf("") }
  val initialWishlist = options?.initialWishlist ?: false
  var wishlist by remember(latLng, facility) { mutableStateOf(initialWishlist) }
  var priority by remember(latLng, facility) { mutableStateOf(Priority.MEDIUM) }
  // このアプリを使う前に行った場所も、登録と同時に訪問済みにできる（行きたいとは独立）。
  var visited by remember(latLng, facility) { mutableStateOf(false) }
  val context = LocalContext.current

  // 施設は開いたら Google から施設情報（カテゴリ・住所）を取得してプレビューする（結果は登録時に使い回し）。
  val details by produceState(knownDetails, latLng, facility) {
    value = knownDetails ?: facility?.let { onFetchPoiDetails(it.lookupId) }
  }
  // 計画から開いたときは、登録済みの施設ならその場所を足す（新しい場所は作らず、登録の処理がその場所を返す）。
  val addExistingLabel = options?.addExistingLabel?.takeIf { registered != null }

  val register = {
    // 名前欄は空で始まるので、入力があれば自分で付けた名前。ただし候補を書き換えずに
    // そのまま確定したときは Google の名前と同じなので、ユーザー名としては残さない。
    val typed = name.trim().ifBlank { null }
    val googleName = initialName?.trim()?.ifBlank { null }
    val userName = typed?.takeIf { it != googleName }
    options?.onRegister?.invoke()
    onRegisterNew(latLng.latitude, latLng.longitude, userName, wishlist, priority, visited, memo.ifBlank { null }, facility)
  }
  // 入力したまま閉じる・別の地点を押す・一覧へ切り替えるときは、登録するかを聞く（登録済みの場所の編集と同じ）。
  // 優先度は行きたいのときだけ出るので、行きたいでなければ変えていても入力に数えない。
  if (unsaved != null) {
    val currentRegister by rememberUpdatedState(register)
    val clearInput = {
      name = ""
      memo = ""
      wishlist = initialWishlist
      priority = Priority.MEDIUM
      visited = false
    }
    DisposableEffect(unsaved, latLng, facility) {
      val attached = unsaved.attach(
        hasChanges = {
          name.isNotBlank() || memo.isNotBlank() || wishlist != initialWishlist || visited ||
            (wishlist && priority != Priority.MEDIUM)
        },
        save = { onDone ->
          currentRegister()
          // 登録は待たずに閉じる。閉じる操作の中でもう一度聞かないよう、入力は消しておく。
          clearInput()
          onDone(true)
        },
        discard = clearInput,
        isNew = true,
      )
      onDispose { unsaved.detach(attached) }
    }
  }

  // 施設なら名前を見出しに。名前を持たない地点は、何をしようとしているかを出す。本文の外に置き、スクロールしても残す。
  SheetHeader(
    title = initialName ?: "この地点を場所として登録",
    // 計画から登録済みの施設を開いたときだけ「登録済み」（その場所を足す）。ふつうは「未登録」。
    badge = { PlaceRegistrationChip(registered = registered != null) },
  )
  SheetFormLayout(
    actions = {
      TextButton(onClick = onDismiss) { Text("やめる") }
      Button(onClick = {
        register()
        // 登録したので聞かずに閉じる。
        closeNow()
      }, modifier = Modifier.testTag("placeRegister")) { Text(addExistingLabel ?: options?.registerLabel ?: "登録") }
    },
  ) {
    PlaceFormBody(
      belowHeading = options?.belowHeading,
      nameField = { PlaceNameField(name = name, onNameChange = { name = it }, prefill = initialName) },
      category = details?.category,
      address = details?.address,
      // 施設のときだけ。空き地点は Google に開く先（施設ページ）が無く、座標にピンが立つだけなので出さない。
      onOpenInMaps = facility?.let {
        { openPlaceInGoogleMaps(context, it.lookupId, latLng.latitude, latLng.longitude, name.ifBlank { initialName ?: "選択した場所" }) }
      },
      memo = memo,
      onMemoChange = { memo = it },
      wishlist = wishlist,
      onWishlistChange = { wishlist = it },
      priority = priority,
      onPriorityChange = { priority = it },
      visitedContent = { VisitedToggle(visited) { visited = it } },
    )
  }
}

/**
 * 地図の場所のシートの見出しに添える「登録済み」「未登録」の印。登録のシートと編集のシートを、ぱっと見で見分けるため。
 * 押せるものではないので、ボタンに見えないよう小さく平らにする（登録済み＝塗り、未登録＝枠だけ）。
 */
@Composable
internal fun PlaceRegistrationChip(registered: Boolean, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Surface(
    shape = MaterialTheme.shapes.small,
    color = if (registered) colors.secondaryContainer else Color.Transparent,
    contentColor = if (registered) colors.onSecondaryContainer else colors.onSurfaceVariant,
    border = if (registered) null else BorderStroke(1.dp, colors.outline),
    modifier = modifier.testTag(if (registered) "placeRegisteredChip" else "placeUnregisteredChip"),
  ) {
    Text(
      text = if (registered) "登録済み" else "未登録",
      style = MaterialTheme.typography.labelMedium,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = PathlySpacing.sm, vertical = PathlySpacing.xxs),
    )
  }
}

/** 場所のシートの施設（POI・検索結果）が登録済みかを引いた結果。 */
private sealed interface RegisteredLookup {
  /** 引いている途中。 */
  data object Checking : RegisteredLookup

  /** 未登録の施設・空き地点（登録のシートを出す）。 */
  data object NotRegistered : RegisteredLookup

  /** その施設を持つ場所が既にある（その場所の編集を出す）。 */
  data class Registered(val place: SameFacilityPlace) : RegisteredLookup
}

/** 購読して読めた場所（[item] が null なら、もう無い）。 */
private data class ObservedPlace(val item: PlaceListItem?)

/**
 * 登録済みの場所を、地図を見ながらその場で編集する編集部。中身は場所一覧から開く詳細と
 * 同じ [PlaceEditorBody]（入口が違うだけで、できることは同じ）。
 */
@Composable
private fun ColumnScope.ExistingPlaceEditor(
  placeId: Uuid,
  onObservePlace: (placeId: Uuid) -> Flow<PlaceListItem?>,
  onObserveVisits: (placeId: Uuid) -> Flow<List<PlaceVisit>>,
  onObserveWishHistory: (placeId: Uuid) -> Flow<List<WishHistoryEntry>>,
  onObservePlans: (placeId: Uuid) -> Flow<List<PlanUsingPlace>>,
  onSaveExisting: (item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) -> Unit,
  onDeletePlace: (placeId: Uuid) -> Unit,
  onOpenTrack: (trackId: Uuid) -> Unit,
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit,
  onFetchNearbyPois: suspend (lat: Double, lng: Double) -> List<PlaceSearchResult>,
  onSearchPredictions: suspend (query: String) -> List<PlacePrediction>,
  onFetchPrediction: suspend (placeId: String) -> PlaceSearchResult?,
  onAddStop: ((item: PlaceListItem) -> Unit)?,
  mergeActions: PlaceMergeActions?,
  openLinkPicker: Boolean,
  onDismiss: () -> Unit,
  closeNow: () -> Unit,
  unsaved: PlaceUnsavedChanges?,
) {
  // 購読なので、保存しても値が古くならない（＝詳細と同じく保存後もシートに留まれる）。
  // 読み込み前（null）と、読んだら場所が無かった（[ObservedPlace.item] が null）を分ける。
  val placeFlow = remember(placeId) { onObservePlace(placeId).map { ObservedPlace(it) } }
  val observed by placeFlow.collectAsStateWithLifecycle(null)
  val lists = rememberPlaceEditorLists(placeId, onObserveVisits, onObserveWishHistory, onObservePlans)

  // 削除されたら（自分で消した・上に開いた画面で消して戻ったときも）閉じる。その場所が無くなったので、保存していない変更があっても聞かない。
  val gone = observed?.let { it.item == null } == true
  LaunchedEffect(gone) { if (gone) closeNow() }

  val loaded = observed?.item
  if (loaded == null) {
    PlaceEditorLoading()
    return
  }

  val state = rememberPlaceEditorState(placeId, initiallyOpenLinkPicker = openLinkPicker)
  val onSave: PlaceSaveAction = { edits, onDone -> onSaveExisting(loaded, edits, onDone) }
  unsaved?.let { AttachPlaceEditor(it, state, loaded, onSave) }

  // 本文は一覧が揃うまで待つ。待つ間に閉じようとしても残っている変更を聞けるよう、上の登録は先に済ませる。
  if (lists == null) {
    PlaceEditorLoading()
    return
  }

  PlaceEditorBody(
    item = loaded,
    visits = lists.visits,
    wishHistory = lists.wishHistory,
    plans = lists.plans,
    onSave = onSave,
    // 消えると購読が null を流し、上の LaunchedEffect がシートを閉じる。
    onDelete = { onDeletePlace(loaded.place.id) },
    onOpenTrack = onOpenTrack,
    onOpenPlan = onOpenPlan,
    onFetchNearbyPois = onFetchNearbyPois,
    onSearchPredictions = onSearchPredictions,
    onFetchPrediction = onFetchPrediction,
    mergeActions = mergeActions,
    state = state,
    // 追加するとシートを閉じるので、保存していない変更があれば先に聞く（［保存］［破棄］のどちらでも追加は続ける）。
    onAddStop = onAddStop?.let { add ->
      {
        val proceed = {
          add(loaded)
          closeNow()
        }
        if (unsaved != null) unsaved.confirmLeave(proceed = proceed) else proceed()
      }
    },
    onClose = onDismiss,
  )
}
