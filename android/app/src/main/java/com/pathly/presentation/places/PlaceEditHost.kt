package com.pathly.presentation.places

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.shared.UndoToken
import com.pathly.presentation.common.CloseInfoWindowWithSheet
import com.pathly.presentation.common.FloatingSheetState
import com.pathly.presentation.common.MapInfoWindowState
import com.pathly.presentation.common.NearbyConfirmPurpose
import com.pathly.presentation.common.NearbyPlaceConfirmDialog
import com.pathly.presentation.common.NearbyRegisterPrompt
import com.pathly.presentation.common.rememberFloatingSheetState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.uuid.Uuid

/**
 * 場所の編集の UI（場所シート・近くに既存の場所があるときの確認・削除の取り消し）が使う操作と状態。
 * 実体は [PlaceEditActions]（各画面の ViewModel が持つ）。画面にはこれ 1 つを渡す。
 *
 * 画面のテストは [None] から必要なものだけを差し替える（`object : PlaceEditUi by PlaceEditUi.None { ... }`）。
 */
interface PlaceEditUi {
  /** 空き地点の登録で近くに既存の場所が見つかったときの確認待ち。 */
  val nearbyRegisterPrompt: StateFlow<NearbyRegisterPrompt?>

  /** 場所を削除した（まとめた）直後の取り消し待ち。 */
  val deleteUndo: StateFlow<PlaceDeleteUndo>

  /**
   * 地図タップ・検索からの場所登録。近くに既存の場所があれば登録せず確認待ちにする。
   * [facility] は施設を選んだとき（空き地点なら null）。[knownDetails] は検索結果のように施設情報を取得済みのとき。[mainPlaceId] は場所詳細の地図から
   * 登録するときの、その場所（主マーカーで見えているので近接確認の対象にしない）。
   */
  fun registerPlaceWithNearbyCheck(
    latitude: Double,
    longitude: Double,
    name: String?,
    wishlist: Boolean,
    priority: Priority,
    visited: Boolean,
    memo: String?,
    facility: PickedFacility?,
    knownDetails: PlaceSearchResult? = null,
    mainPlaceId: Uuid? = null,
  )

  fun confirmNearbyLink()
  fun confirmNearbyNew()
  fun dismissNearbyPrompt()

  fun observePlace(placeId: Uuid): Flow<PlaceListItem?>
  fun visitsFor(placeId: Uuid): Flow<List<PlaceVisit>>
  fun wishHistoryFor(placeId: Uuid): Flow<List<WishHistoryEntry>>

  /** この場所を入れた計画（計画の一覧と同じ並び）。 */
  fun plansFor(placeId: Uuid): Flow<List<PlanUsingPlace>>

  fun savePlaceEdits(item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit = {})

  /** 施設の詳細（登録のシートのプレビュー）。[lookupId] は [PickedFacility.lookupId]。 */
  suspend fun fetchPoiDetails(lookupId: String): PlaceSearchResult?
  suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult>
  suspend fun predictPlaces(query: String): List<PlacePrediction>
  suspend fun fetchPlaceResult(placeId: String): PlaceSearchResult?

  fun deletePlace(placeId: Uuid)
  fun consumeDeleteUndo()
  fun undoDelete(undoToken: UndoToken)

  fun mergeIntoSameFacility(placeId: Uuid, placeName: String?, other: SameFacilityPlace)

  /** [googlePlaceId] の施設を [exceptPlaceId] 以外の場所が持っていればその場所（施設を選んだ直後に確かめる）。 */
  suspend fun loadPlaceHoldingFacility(googlePlaceId: String, exceptPlaceId: Uuid): SameFacilityPlace? = null

  /**
   * 選んだ施設を持つ場所（登録済みなら、登録のシートでなくその場所の編集を開く）。地図のアイコンは、初めて押したときだけ
   * 通信して確かめる（→ adr/0083）。
   */
  suspend fun registeredPlaceFor(facility: PickedFacility): SameFacilityPlace?
  suspend fun mergeCandidates(item: PlaceListItem): List<PlaceWithDistance>
  fun keepAsSeparatePlace(placeId: Uuid)

  /** 何もしない（画面のテストや、場所の編集を使わない呼び出し元の既定）。 */
  object None : PlaceEditUi {
    override val nearbyRegisterPrompt: StateFlow<NearbyRegisterPrompt?> = MutableStateFlow(null)
    override val deleteUndo: StateFlow<PlaceDeleteUndo> = MutableStateFlow(PlaceDeleteUndo())

    override fun registerPlaceWithNearbyCheck(
      latitude: Double,
      longitude: Double,
      name: String?,
      wishlist: Boolean,
      priority: Priority,
      visited: Boolean,
      memo: String?,
      facility: PickedFacility?,
      knownDetails: PlaceSearchResult?,
      mainPlaceId: Uuid?,
    ) = Unit

    override fun confirmNearbyLink() = Unit
    override fun confirmNearbyNew() = Unit
    override fun dismissNearbyPrompt() = Unit
    override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = emptyFlow()
    override fun visitsFor(placeId: Uuid): Flow<List<PlaceVisit>> = flowOf(emptyList())
    override fun wishHistoryFor(placeId: Uuid): Flow<List<WishHistoryEntry>> = flowOf(emptyList())
    override fun plansFor(placeId: Uuid): Flow<List<PlanUsingPlace>> = flowOf(emptyList())
    override fun savePlaceEdits(item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) = onDone(PlaceSaveOutcome.Saved)

    override suspend fun fetchPoiDetails(lookupId: String): PlaceSearchResult? = null
    override suspend fun registeredPlaceFor(facility: PickedFacility): SameFacilityPlace? = null
    override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = emptyList()
    override suspend fun predictPlaces(query: String): List<PlacePrediction> = emptyList()
    override suspend fun fetchPlaceResult(placeId: String): PlaceSearchResult? = null
    override fun deletePlace(placeId: Uuid) = Unit
    override fun consumeDeleteUndo() = Unit
    override fun undoDelete(undoToken: UndoToken) = Unit
    override fun mergeIntoSameFacility(placeId: Uuid, placeName: String?, other: SameFacilityPlace) = Unit
    override suspend fun mergeCandidates(item: PlaceListItem): List<PlaceWithDistance> = emptyList()
    override fun keepAsSeparatePlace(placeId: Uuid) = Unit
  }
}

/** 場所の編集部の「まとめる」操作（同じ施設への答え・手でまとめる）を [PlaceEditUi] から作る。 */
internal fun PlaceEditUi.mergeActions(): PlaceMergeActions = PlaceMergeActions(
  onMerge = { item, other -> mergeIntoSameFacility(item.place.id, item.displayName, other) },
  onKeepSeparate = { keepAsSeparatePlace(it.place.id) },
  onFindMergeCandidates = this::mergeCandidates,
  onFindSameFacility = { googlePlaceId, item -> loadPlaceHoldingFacility(googlePlaceId, item.place.id) },
)

/** [placeEdit] の削除の取り消しを [snackbarHostState] に出す（[PlaceDeleteUndoEffect] のつなぎ込み）。 */
@Composable
internal fun PlaceDeleteUndoEffect(placeEdit: PlaceEditUi, snackbarHostState: SnackbarHostState) {
  val undo by placeEdit.deleteUndo.collectAsStateWithLifecycle()
  PlaceDeleteUndoEffect(undo, snackbarHostState, placeEdit::undoDelete, placeEdit::consumeDeleteUndo)
}

/**
 * 場所の操作の UI のつなぎ込み。記録画面・経路詳細・場所タブ（詳細・地図で追加）で使う。
 *
 * - [target] があれば場所シート（[PlaceActionSheet]）を出す。シートは**この関数を置いた位置**に重なるので、
 *   画面の Box の中で、重ね順を保ちたい位置に置く。
 * - 近くに既存の場所があるときの確認ダイアログを出す。
 * - 登録済みの場所の編集に保存していない変更（登録のシートなら入力）があるまま閉じる・[target] が変わるときは、
 *   「保存していない変更があります」と聞いてから閉じる・入れ替える（→ docs/specs/places.md の「編集して保存する」）。
 *   ［編集を続ける］なら元のシートのままにし、[onRestoreTarget] で呼び出し側の対象を元に戻してもらう。
 * - [snackbarHostState] を渡すと、場所の削除（まとめる）の「取り消す」をそこに出す。削除の取り消しを
 *   別の画面に任せるとき（場所詳細は一覧に戻ってから出す）は渡さない。
 *
 * @param onOpenTrack 「この場所を含むお出掛け」・行きたいの履歴の行から、その経路の詳細を開く。渡し忘れると押しても何も起きないので、既定値は置かない。
 * @param onOpenPlan 「この場所を入れた計画」の行から、その計画の詳細を開く。
 * @param infoWindow シートと一緒に閉じるマーカーの吹き出し。
 * @param sheetState 地図の下パディングをシートに合わせたい画面は、自分で作った state を渡す。
 * @param onAddStop 既存の場所を「立ち寄りに追加」する（記録中だけ）。null なら出さない。
 * @param mainPlaceId 場所詳細の地図から登録するときの、その場所（→ [PlaceEditUi.registerPlaceWithNearbyCheck]）。
 * @param registerOptions 計画の詳細から登録するときの違い（足す日・行きたいの初期・登録のボタンの文言）。
 * @param onRestoreTarget 聞いて［編集を続ける］を選んだときに、呼び出し側の対象を元（いま出ているシート）に戻す。必ず渡す。
 * @param unsaved シートの外の操作（場所タブの一覧への切り替えなど）の前にも聞きたい画面は、自分で作って渡す。
 */
@Composable
internal fun PlaceEditHost(
  placeEdit: PlaceEditUi,
  target: PlaceSheetTarget?,
  onDismiss: () -> Unit,
  onOpenTrack: (trackId: Uuid) -> Unit,
  modifier: Modifier = Modifier,
  infoWindow: MapInfoWindowState? = null,
  snackbarHostState: SnackbarHostState? = null,
  sheetState: FloatingSheetState? = null,
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit = { _, _ -> },
  onAddStop: ((item: PlaceListItem) -> Unit)? = null,
  mainPlaceId: Uuid? = null,
  registerOptions: PlaceRegisterOptions? = null,
  onRestoreTarget: (PlaceSheetTarget) -> Unit = {},
  unsaved: PlaceUnsavedChanges = rememberPlaceUnsavedChanges(),
) {
  if (snackbarHostState != null) PlaceDeleteUndoEffect(placeEdit, snackbarHostState)

  // いま出しているシートの対象。[target] が変わっても、保存していない変更があれば聞き終わるまでは前のシートのまま。
  var shown by remember { mutableStateOf(target) }
  val currentOnRestoreTarget by rememberUpdatedState(onRestoreTarget)
  LaunchedEffect(target) {
    if (target == shown) {
      // 聞いている間に呼び出し側が元の対象に戻した（ほかの操作で）なら、聞くのをやめる。
      unsaved.cancel()
      return@LaunchedEffect
    }
    val current = shown
    // 同じ場所のまま対象だけが変わる（施設の選び直しを開く）なら、編集は場所ごとに残るので聞かない。
    if (current is PlaceSheetTarget.Existing && target is PlaceSheetTarget.Existing && current.placeId == target.placeId) {
      shown = target
      return@LaunchedEffect
    }
    unsaved.confirmLeave(
      keep = { current?.let { currentOnRestoreTarget(it) } },
      proceed = { shown = target },
    )
  }
  // 聞かずに閉じる（聞き終わった後・その場所が無くなったとき）。
  val closeNow = {
    shown = null
    onDismiss()
  }

  shown?.let { t ->
    infoWindow?.let { CloseInfoWindowWithSheet(it) }
    PlaceActionSheet(
      target = t,
      // 戻る・「閉じる」は、保存していない変更があれば聞いてから閉じる。
      onDismiss = { unsaved.confirmLeave(proceed = closeNow) },
      closeNow = closeNow,
      unsaved = unsaved,
      onFetchPoiDetails = placeEdit::fetchPoiDetails,
      onFindRegistered = placeEdit::registeredPlaceFor,
      onObservePlace = placeEdit::observePlace,
      onObserveVisits = placeEdit::visitsFor,
      onObserveWishHistory = placeEdit::wishHistoryFor,
      onObservePlans = placeEdit::plansFor,
      // POI か空き地点か、近接確認が要るかの判断は ViewModel（PlaceEditUseCase）が持つ。
      // 検索で選んだ場所は施設情報を取得済みなので、それを渡して引き直させない。
      onRegisterNew = { lat, lng, name, wishlist, priority, visited, memo, facility ->
        placeEdit.registerPlaceWithNearbyCheck(
          lat,
          lng,
          name,
          wishlist,
          priority,
          visited,
          memo,
          facility,
          knownDetails = (t as? PlaceSheetTarget.NewSearchResult)?.result,
          mainPlaceId = mainPlaceId,
        )
      },
      onSaveExisting = placeEdit::savePlaceEdits,
      onDeletePlace = placeEdit::deletePlace,
      onOpenTrack = onOpenTrack,
      onOpenPlan = onOpenPlan,
      // 地図の施設・検索結果から開いた登録済みの場所も、場所として覚えておく（戻ったときに同じシートを出すため
      // → [rememberPlaceSheetTarget]）。出ているシートは同じ場所のままなので、保存していない変更は聞かない。
      onBeforeOpenOther = { placeId ->
        if (t !is PlaceSheetTarget.Existing) {
          val existing = PlaceSheetTarget.Existing(placeId)
          shown = existing
          onRestoreTarget(existing)
        }
      },
      onFetchNearbyPois = placeEdit::nearbyPois,
      onSearchPredictions = placeEdit::predictPlaces,
      onFetchPrediction = placeEdit::fetchPlaceResult,
      onAddStop = onAddStop,
      mergeActions = placeEdit.mergeActions(),
      modifier = modifier,
      sheetState = sheetState ?: rememberFloatingSheetState(peekFraction = PLACE_SHEET_PEEK_FRACTION),
      registerOptions = registerOptions,
    )
  }
  UnsavedPlaceChangesDialog(unsaved)

  // 近接確認: 近くの既存に紐付け／新規で登録。
  val nearbyRegisterPrompt by placeEdit.nearbyRegisterPrompt.collectAsStateWithLifecycle()
  nearbyRegisterPrompt?.let { prompt ->
    NearbyPlaceConfirmDialog(
      place = prompt.nearby,
      purpose = NearbyConfirmPurpose.REGISTER_PLACE,
      onLink = placeEdit::confirmNearbyLink,
      onCreateNew = placeEdit::confirmNearbyNew,
      onDismiss = placeEdit::dismissNearbyPrompt,
    )
  }
}
