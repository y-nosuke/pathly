package com.pathly.presentation.places

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pathly.R
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlacePrediction
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.PlaceWithDistance
import com.pathly.domain.model.Priority
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.domain.model.UnrecordedVisit
import com.pathly.domain.model.WishFulfillment
import com.pathly.presentation.common.NearbyCandidatePickerDialog
import com.pathly.presentation.common.SameFacilityDialog
import com.pathly.presentation.common.SheetFormLayout
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.common.SheetTodoBanner
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 場所をほかの場所にまとめる操作。同じ施設と分かった場所への答え（→ adr/0037）と、
 * 手でまとめる「ほかの場所とまとめる」（→ docs/specs/places.md）の両方で使う。
 * 同じ施設のときの「別の施設を選び直す」は編集部の中で「Google の施設を選び直す」を開くので、ここには持たない。
 */
class PlaceMergeActions(
  /** [item] を相手 [other] にまとめる（[item] は消える）。 */
  val onMerge: (item: PlaceListItem, other: SameFacilityPlace) -> Unit,
  /** 施設情報なしで、別の場所として残す。 */
  val onKeepSeparate: (item: PlaceListItem) -> Unit,
  /** 手でまとめる相手の候補（[item] の近くのほかの場所、近い順）。 */
  val onFindMergeCandidates: suspend (item: PlaceListItem) -> List<PlaceWithDistance>,
  /** [googlePlaceId] の施設をほかの場所（[item] 以外）がもう持っていればその場所。施設を選んだ直後に確かめる。 */
  val onFindSameFacility: suspend (googlePlaceId: String, item: PlaceListItem) -> SameFacilityPlace? = { _, _ -> null },
)

/**
 * 場所の編集部のうち、本文の外（⋮ のメニュー・ダイアログ）からも触る状態。
 * 場所詳細は ⋮ を上のバーに置くので、本文と上のバーの両方から同じものを触れるよう、画面側で作って渡す。
 */
@Stable
class PlaceEditorState internal constructor(initiallyOpenLinkPicker: Boolean) {
  /** 「Googleで情報を取得」（施設を選ぶ）ダイアログの開閉。 */
  var linkPickerOpen by mutableStateOf(initiallyOpenLinkPicker)

  /** 名前を付ける・直すダイアログの開閉（見出しを押して開く）。 */
  var renameOpen by mutableStateOf(false)

  /** 「ほかの場所とまとめる」ダイアログの開閉。 */
  var mergePickerOpen by mutableStateOf(false)

  /** 同じ施設の確認ダイアログの開閉。 */
  var sameFacilityDialogOpen by mutableStateOf(false)

  /**
   * 施設を選んだ直後に、その施設をもう持っている場所が見つかった（選んだ施設はまだ溜めない）。
   * まとめる・選び直す・別のまま残す・やめるを聞く（→ docs/specs/places.md の「同じ施設の場所が 2 つになったとき」）。
   */
  var pickedSameFacility by mutableStateOf<SameFacilityPlace?>(null)

  /** 「Googleで情報を取得」で選んだ施設。即保存せず、ここに溜めて「保存」で確定する。 */
  var pendingLink by mutableStateOf<PlaceSearchResult?>(null)

  /**
   * 施設を選んで保存した直後か。保存で同じ施設の相手が見つかったら、その場でダイアログを出すため
   * （保存は ViewModel で非同期に走るので、結果は購読している場所の変化で知る）。
   */
  var awaitingLinkResult by mutableStateOf(false)

  // 名前も含めて、編集は「保存」でまとめて確定する（何が未保存かを一目で分かるように）。保存していない値だけを持ち、
  // null は保存済みのまま。本文の外（画面）に置くので、場所詳細で別のシートが出て本文が引っ込んでも消えない。
  private var nameEdit by mutableStateOf<String?>(null)
  private var noteEdit by mutableStateOf<String?>(null)
  private var visitedEdit by mutableStateOf<Boolean?>(null)

  // 行きたい・優先度は行きたいの行（wishlistId）ごとに覚える。行きたいを外した・行って終わった（行が変わった）ら保存済みに戻す。
  private var wishlistEdit by mutableStateOf<Boolean?>(null)
  private var priorityEdit by mutableStateOf<Priority?>(null)
  private var editedWishlistId by mutableStateOf<Long?>(null)

  /** 「記録なしで行った」のダイアログ（行った日を選ぶ）の開閉。 */
  var unrecordedVisitDialogOpen by mutableStateOf(false)

  // 「記録なしで行った」（→ adr/0064）。保存で確定するまでここに溜める。どの行きたいを終えるかで覚え、
  // その行きたいが無くなったら（保存した・ほかで終わった）溜めていないことになる。日付は epochDay（null は分からない）。
  private var unrecordedWishlistId by mutableStateOf<Long?>(null)
  private var unrecordedEpochDay by mutableStateOf<Long?>(null)

  /** 自分で付ける名前（保存していない名前があればそれ。空は名前なし）。 */
  fun name(item: PlaceListItem): String = nameEdit ?: item.place.name.orEmpty()

  /** 見出しに出す名前。保存していない名前もすぐ見出しに出す（空なら Google の名前などに戻した姿）。 */
  fun displayName(item: PlaceListItem): String = item.place.copy(name = name(item).trim().ifEmpty { null }).displayName

  fun note(item: PlaceListItem): String = noteEdit ?: item.note.orEmpty()

  // 記録なしで行ったなら、保存すると行きたいは外れ、訪問済みになる。保存の前からその姿で見せる。
  fun visited(item: PlaceListItem): Boolean = unrecordedVisit(item) != null || (visitedEdit ?: item.isManuallyVisited)
  fun wishlist(item: PlaceListItem): Boolean = unrecordedVisit(item) == null && (wishlistEdit?.takeIf { editedWishlistId == item.wishlistId } ?: item.isWishlisted)
  fun priority(item: PlaceListItem): Priority = priorityEdit?.takeIf { editedWishlistId == item.wishlistId } ?: savedPriority(item)

  /** 溜めている「記録なしで行った」（無ければ null）。 */
  fun unrecordedVisit(item: PlaceListItem): UnrecordedVisit? {
    val wishlistId = unrecordedWishlistId ?: return null
    if (wishlistId != item.wishlistId) return null
    return UnrecordedVisit(unrecordedEpochDay?.let(LocalDate::ofEpochDay))
  }

  /** 「記録なしで行った」を溜める。[visit] が null か、いま行きたいでなければ溜めない（溜めていたのも消す）。 */
  fun setUnrecordedVisit(item: PlaceListItem, visit: UnrecordedVisit?) {
    if (visit == null || item.wishlistId == null) {
      unrecordedWishlistId = null
      unrecordedEpochDay = null
      return
    }
    unrecordedWishlistId = item.wishlistId
    unrecordedEpochDay = visit.visitedOn?.toEpochDay()
  }

  fun setName(value: String) {
    nameEdit = value
  }

  fun setNote(value: String) {
    noteEdit = value
  }

  fun setVisited(value: Boolean) {
    visitedEdit = value
  }

  fun setWishlist(item: PlaceListItem, value: Boolean) {
    // 記録なしで行ったのを溜めているときに行きたいを入れ直したら、行ったのはやめる。
    if (value) setUnrecordedVisit(item, null)
    keyWishlistEdits(item)
    wishlistEdit = value
  }

  fun setPriority(item: PlaceListItem, value: Priority) {
    keyWishlistEdits(item)
    priorityEdit = value
  }

  private fun keyWishlistEdits(item: PlaceListItem) {
    if (editedWishlistId == item.wishlistId) return
    wishlistEdit = null
    priorityEdit = null
    editedWishlistId = item.wishlistId
  }

  /** 保存していない変更があるか（「保存」を押せるか・閉じるときに聞くか）。 */
  fun hasChanges(item: PlaceListItem): Boolean {
    val wishlist = wishlist(item)
    return name(item).trim() != item.place.name.orEmpty().trim() ||
      note(item).trim() != item.note.orEmpty().trim() ||
      wishlist != item.isWishlisted ||
      (wishlist && priority(item) != savedPriority(item)) ||
      (item.visitCount == 0 && visited(item) != item.isManuallyVisited) ||
      unrecordedVisit(item) != null ||
      pendingLink != null
  }

  /** 今の編集を [onSave] で保存する。 */
  fun save(item: PlaceListItem, onSave: PlaceSaveAction) {
    if (pendingLink != null) awaitingLinkResult = true
    onSave(name(item).trim(), note(item), wishlist(item), priority(item), visited(item), pendingLink, unrecordedVisit(item))
    // 保存したら紐付け予定・記録なしで行ったは消化済み。残すとボタンが活性のまま・予定表示が残るため確実にクリアする。
    pendingLink = null
    // 記録なしで行ったを保存すると、訪問済みの印は DB が持つ。溜めていた訪問済みの切り替えを残すと、
    // 保存の後に未訪問に見えて「変更あり」になり、もう一度保存すると印を消してしまう。
    if (unrecordedVisit(item) != null) visitedEdit = null
    setUnrecordedVisit(item, null)
    // 行きたい・優先度は渡したので、溜めた値を捨てて保存済み（DB）の値に任せる。残すと、行きたいの無い場所で
    // 付けた変更（行の id なしで覚える）が、後で行きたいが無くなったとき（記録なしで行った・ほかで外した）に
    // また当てはまり、行きたいが付いた姿で「変更あり」に戻る。
    wishlistEdit = null
    priorityEdit = null
    editedWishlistId = null
  }

  /** 保存していない変更を捨てて、保存済みの値に戻す。 */
  fun discard() {
    nameEdit = null
    noteEdit = null
    visitedEdit = null
    wishlistEdit = null
    priorityEdit = null
    pendingLink = null
    unrecordedWishlistId = null
    unrecordedEpochDay = null
  }

  private fun savedPriority(item: PlaceListItem): Priority = item.priority ?: Priority.MEDIUM

  companion object {
    /**
     * 保存していない値（名前・メモ・訪問済み・行きたい・優先度・記録なしで行った）を、画面を作り直しても残す（ほかの画面へ進んで戻る・タブを移る）。
     * 聞かずに捨てないため。開いているダイアログと、選んだ施設（[pendingLink]）は残さない。
     */
    val Saver: Saver<PlaceEditorState, Any> = listSaver(
      save = {
        listOf(
          it.nameEdit,
          it.noteEdit,
          it.visitedEdit,
          it.wishlistEdit,
          it.priorityEdit?.name,
          it.editedWishlistId,
          it.unrecordedWishlistId,
          it.unrecordedEpochDay,
        )
      },
      restore = { v ->
        PlaceEditorState(initiallyOpenLinkPicker = false).apply {
          nameEdit = v[0] as String?
          noteEdit = v[1] as String?
          visitedEdit = v[2] as Boolean?
          wishlistEdit = v[3] as Boolean?
          priorityEdit = (v[4] as String?)?.let(Priority::valueOf)
          editedWishlistId = v[5] as Long?
          unrecordedWishlistId = v[6] as Long?
          unrecordedEpochDay = v[7] as Long?
        }
      },
    )
  }
}

/** 場所の編集の保存（名前・メモ・行きたい・優先度・訪問済み・紐付ける施設・記録なしで行った）。 */
internal typealias PlaceSaveAction = (name: String, note: String, wishlist: Boolean, priority: Priority, visited: Boolean, link: PlaceSearchResult?, unrecordedVisit: UnrecordedVisit?) -> Unit

/** [PlaceEditorState] を場所ごとに作る（別の場所に切り替わったら作り直す。保存していない値は画面を作り直しても残す）。 */
@Composable
internal fun rememberPlaceEditorState(placeId: Long, initiallyOpenLinkPicker: Boolean = false): PlaceEditorState = rememberSaveable(placeId, saver = PlaceEditorState.Saver) { PlaceEditorState(initiallyOpenLinkPicker) }

/**
 * **登録済みの場所を編集する唯一の本体。**
 *
 * 入口は2つある（場所一覧から選ぶ／地図上のマーカーをタップする）が、出てくる中身と
 * できることはこれ1つに統一する。入口ごとに機能が違うと、どちらから開いたかを覚えていないと
 * 何ができるか分からなくなるため（以前は地図側に Google 紐付け・訪問履歴・削除が無かった）。
 *
 * [FloatingSheet][com.pathly.presentation.common.FloatingSheet] の content に置く。並びは段（→ docs/designs/ui-direction.md）に沿う:
 * 見出しの行（[showHeader]。名前と ⋮）→ 本文（確認待ち → 主役: 行きたい・優先度・訪問済み・メモ →
 * 脇役: 業種・住所・Google マップで開く → 訪問履歴）→ 下端に固定する操作の行（閉じる・立ち寄りに追加・保存）。
 * 自分で付ける名前は、経路の名前と同じく見出しを押して開くダイアログで付け、ほかの欄と一緒に「保存」で確定する
 * （ダイアログは［決める］で閉じる。空にすると Google の名前に戻る）。
 * しまうもの（Google 施設を選び直す・ほかの場所とまとめる・削除）は ⋮（[PlaceEditorMenuItems]）の中。
 * 地図・カメラ・戻る操作は画面側が持つ。
 *
 * @param showHeader 見出しの行（名前と ⋮）を出すか。場所詳細は上のバーに見出しと ⋮ があるので出さない。
 * @param hostDialogs ダイアログをここで出すか。上のバーの ⋮ から開く場所詳細は、本文が畳まれていても
 *   出せるよう画面側で [PlaceEditorDialogs] を置く。
 */
@Composable
internal fun ColumnScope.PlaceEditorBody(
  item: PlaceListItem,
  visits: List<PlaceVisit>,
  onSave: PlaceSaveAction,
  onDelete: () -> Unit,
  onOpenTrack: (trackId: Long) -> Unit,
  // 「Googleで情報を取得」用: 登録座標の近くの POI 候補を取得し、選んだ施設を紐付ける。
  onFetchNearbyPois: suspend (lat: Double, lng: Double) -> List<PlaceSearchResult>,
  // 座標がずれて周辺に出ない施設用: 名前で検索するフォールバック。
  onSearchPredictions: suspend (query: String) -> List<PlacePrediction>,
  onFetchPrediction: suspend (placeId: String) -> PlaceSearchResult?,
  // 同じ施設の確認待ちへの答え・手でまとめる。null なら確認待ちとまとめるを出さない。
  mergeActions: PlaceMergeActions?,
  state: PlaceEditorState = rememberPlaceEditorState(item.place.id),
  showHeader: Boolean = true,
  hostDialogs: Boolean = true,
  // 記録中に地図から開いたときだけ出る「立ち寄りに追加」。null なら出さない。
  onAddStop: (() -> Unit)? = null,
  // シートから開いたときの「閉じる」。null なら出さない。
  onClose: (() -> Unit)? = null,
  // 行きたいで行った回ごとの一覧（「行きたいで N 回行った」を押すと開く → adr/0065）。
  wishHistory: List<WishFulfillment> = emptyList(),
) {
  val context = LocalContext.current
  var wishHistoryOpen by rememberSaveable(item.place.id) { mutableStateOf(false) }

  // 編集（名前も）は [state] に溜め、「保存」でまとめて確定する。
  val hasChanges = state.hasChanges(item)

  if (showHeader) {
    PlaceEditorHeader(
      title = state.displayName(item),
      onTitleClick = { state.renameOpen = true },
      titleClickLabel = renameLabel(state.name(item)),
    ) { close ->
      PlaceEditorMenuItems(item = item, state = state, canMerge = mergeActions != null, onDelete = onDelete, close = close)
    }
  }

  SheetFormLayout(
    // 「保存」しか無い行（場所詳細）は、変更があるときだけ出す（押せない保存でシートの下を取らないように）。
    // 閉じる・立ち寄りに追加があるマーカーのシートは常に出す。
    showActions = hasChanges || onClose != null || onAddStop != null,
    actions = {
      onClose?.let { TextButton(onClick = it) { Text("閉じる") } }
      // 記録中のみ「立ち寄りに追加」（この訪問を既存 place にひも付ける）。
      onAddStop?.let { OutlinedButton(onClick = it) { Text("立ち寄りに足す") } }
      Button(
        onClick = { state.save(item, onSave) },
        enabled = hasChanges,
        modifier = Modifier.testTag("placeSave"),
      ) {
        Text("保存")
      }
    },
  ) {
    // 同じ施設の確認待ち（場所を取得・自動の名前付けで分かったもの → adr/0037）。出ているときだけの「やること」なので先頭に。
    val sameFacility = item.sameFacility
    if (sameFacility != null && mergeActions != null) {
      SheetTodoBanner(
        text = "確認待ち: 「${sameFacility.name ?: "名前の無い場所"}」と同じ施設のようです",
        onClick = { state.sameFacilityDialogOpen = true },
        modifier = Modifier.testTag("placeSameFacilityPending"),
      )
      Spacer(modifier = Modifier.height(PathlySpacing.md))
    }

    // 選んだ施設は保存で確定する（即保存しない）。未保存の紐付け予定をここに見せる。
    state.pendingLink?.let { link ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = PathlySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "紐付け予定: ${link.name ?: "（名称不明）"}（保存で確定）",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { state.pendingLink = null }) { Text("取り消す") }
      }
    }

    PlaceFormBody(
      // 場所詳細（見出しの行を出さない）は上のバーの名前の下に業種があるので、シートでは繰り返さない。
      category = if (showHeader) item.place.category else null,
      address = item.place.googleAddress,
      onOpenInMaps = {
        openPlaceInGoogleMaps(context, item.place.googlePlaceId, item.place.latitude, item.place.longitude, item.displayName)
      },
      memo = state.note(item),
      onMemoChange = state::setNote,
      wishlist = state.wishlist(item),
      onWishlistChange = { state.setWishlist(item, it) },
      priority = state.priority(item),
      onPriorityChange = { state.setPriority(item, it) },
      wishlistHistory = wishlistHistoryText(item),
      onWishlistHistoryClick = if (wishHistory.isNotEmpty()) {
        { wishHistoryOpen = true }
      } else {
        null
      },
      // 保存済みの行きたいがあり、行きたいのままのときだけ「記録なしで行った」を出す（→ adr/0064）。
      onUnrecordedVisit = if (item.wishlistId != null) {
        { state.unrecordedVisitDialogOpen = true }
      } else {
        null
      },
      unrecordedVisit = state.unrecordedVisit(item)?.let(::unrecordedVisitText),
      onCancelUnrecordedVisit = { state.setUnrecordedVisit(item, null) },
      // 立ち寄り記録がある場所は自動で訪問済み（切替不可・件数を表示）。無ければ手動トグル。
      // 訪問済みは行きたいとは別の軸なので、行きたい行の有無ではなく場所そのものに紐付けて覚える。
      visitedContent = if (item.visitCount > 0) {
        { VisitedByStopsChip(item.visitCount) }
      } else {
        // 記録なしで行ったのを溜めている間は、保存で訪問済みになるので切り替えさせない。
        { VisitedToggle(state.visited(item), enabled = state.unrecordedVisit(item) == null, onVisitedChange = state::setVisited) }
      },
    )

    if (visits.isNotEmpty()) {
      Spacer(modifier = Modifier.height(PathlySpacing.lg))
      HorizontalDivider()
      Spacer(modifier = Modifier.height(PathlySpacing.md))
      Text(
        text = "この場所を含むお出掛け（${visits.size}件）",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
      )
      Spacer(modifier = Modifier.height(PathlySpacing.xs))
      visits.forEach { visit ->
        VisitRow(visit = visit, onClick = { onOpenTrack(visit.trackId) })
        HorizontalDivider()
      }
    }
  }

  if (wishHistoryOpen) {
    WishHistoryDialog(
      history = wishHistory,
      onOpenTrack = { trackId ->
        wishHistoryOpen = false
        onOpenTrack(trackId)
      },
      onDismiss = { wishHistoryOpen = false },
    )
  }

  if (hostDialogs) {
    PlaceEditorDialogs(
      item = item,
      state = state,
      mergeActions = mergeActions,
      onFetchNearbyPois = onFetchNearbyPois,
      onSearchPredictions = onSearchPredictions,
      onFetchPrediction = onFetchPrediction,
    )
  }
}

/** シートの見出しの行（場所の名前・「登録済み」と ⋮）。地図のマーカーから開くシートで使う（場所詳細は上のバーにある）。 */
@Composable
private fun PlaceEditorHeader(
  title: String,
  onTitleClick: () -> Unit,
  titleClickLabel: String,
  menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
  var menuOpen by rememberSaveable { mutableStateOf(false) }
  SheetHeader(
    title = title,
    onTitleClick = onTitleClick,
    titleClickLabel = titleClickLabel,
    hasActions = true,
    // 地図から開くシートは、登録のシート（未登録）と見分けられるように「登録済み」を添える。
    badge = { PlaceRegistrationChip(registered = true) },
  ) {
    Box {
      IconButton(onClick = { menuOpen = true }) {
        Icon(painter = painterResource(R.drawable.ic_more_vert), contentDescription = "その他の操作")
      }
      DropdownMenu(
        expanded = menuOpen,
        onDismissRequest = { menuOpen = false },
        modifier = Modifier
          .widthIn(min = 220.dp)
          .testTag("placeEditorMenu"),
      ) {
        menu { menuOpen = false }
      }
    }
  }
}

/**
 * 場所の ⋮ の中身（しまうもの）: Google 施設を選び直す（無ければ取得）・ほかの場所とまとめる・この場所を削除。
 * 場所詳細は上のバーの ⋮、地図のマーカーから開くシートは見出しの行の ⋮ に入れる。
 */
@Composable
internal fun ColumnScope.PlaceEditorMenuItems(
  item: PlaceListItem,
  state: PlaceEditorState,
  canMerge: Boolean,
  onDelete: () -> Unit,
  close: () -> Unit,
) {
  // Google 施設情報の取得・紐付け。ID の無い場所（オフライン記録・手動登録）に住所・カテゴリ・正確な座標を補える。
  DropdownMenuItem(
    text = { Text(if (item.place.googlePlaceId == null) "Google で情報を取得" else "Google の施設を選び直す") },
    onClick = {
      close()
      state.linkPickerOpen = true
    },
  )
  // 手でまとめる（Google の施設で見分けられない重複 → docs/specs/places.md）。
  if (canMerge) {
    DropdownMenuItem(
      text = { Text("ほかの場所とまとめる") },
      onClick = {
        close()
        state.mergePickerOpen = true
      },
    )
  }
  HorizontalDivider()
  // 立ち寄り記録がある場所は削除不可（記録を残すため）。押せない理由をその下に添える。
  val canDelete = item.visitCount == 0
  DropdownMenuItem(
    text = {
      Column {
        Text(
          text = "この場所を削除",
          color = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
        if (!canDelete) {
          Text(
            text = "立ち寄り記録があるため削除できません",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else if (item.planCount > 0) {
          // 消すと計画の行も消える（取り消しで戻る → adr/0050）。
          Text(
            text = "${item.planCount} 件の計画から外れます",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    },
    enabled = canDelete,
    onClick = {
      close()
      onDelete()
    },
  )
}

/** 場所の編集部のダイアログ（名前・施設を選ぶ・ほかの場所とまとめる・同じ施設の確認）。開閉は [state] が持つ。 */
@Composable
internal fun PlaceEditorDialogs(
  item: PlaceListItem,
  state: PlaceEditorState,
  mergeActions: PlaceMergeActions?,
  onFetchNearbyPois: suspend (lat: Double, lng: Double) -> List<PlaceSearchResult>,
  onSearchPredictions: suspend (query: String) -> List<PlacePrediction>,
  onFetchPrediction: suspend (placeId: String) -> PlaceSearchResult?,
) {
  val scope = rememberCoroutineScope()
  // 施設を選んで保存したあと、同じ施設の相手が見つかったらその場で確認を出す
  // （選んだ直後にも確かめるので、ふつうは起きない。確かめた後に別の所で同じ施設が付いたときの受け皿）。
  LaunchedEffect(item.sameFacility, item.place.googlePlaceId) {
    if (!state.awaitingLinkResult) return@LaunchedEffect
    if (item.sameFacility != null) {
      state.sameFacilityDialogOpen = true
      state.awaitingLinkResult = false
    } else if (item.place.googlePlaceId != null) {
      state.awaitingLinkResult = false
    }
  }

  if (state.unrecordedVisitDialogOpen) {
    UnrecordedVisitDialog(
      onDecide = { visit ->
        state.unrecordedVisitDialogOpen = false
        state.setUnrecordedVisit(item, visit)
      },
      onDismiss = { state.unrecordedVisitDialogOpen = false },
    )
  }

  val pendingSameFacility = item.sameFacility
  if (state.sameFacilityDialogOpen && pendingSameFacility != null && mergeActions != null) {
    SameFacilityDialog(
      placeName = item.displayName,
      otherName = pendingSameFacility.name,
      onMerge = {
        state.sameFacilityDialogOpen = false
        mergeActions.onMerge(item, pendingSameFacility)
      },
      onPickAnother = {
        state.sameFacilityDialogOpen = false
        state.linkPickerOpen = true
      },
      onKeepSeparate = {
        state.sameFacilityDialogOpen = false
        mergeActions.onKeepSeparate(item)
      },
      onDismiss = { state.sameFacilityDialogOpen = false },
    )
  }

  // 施設を選んだ直後に、同じ施設の場所が見つかったとき（保存の前に聞く。選んだ施設はまだ溜めていない）。
  val picked = state.pickedSameFacility
  if (picked != null && mergeActions != null) {
    SameFacilityDialog(
      placeName = state.displayName(item),
      otherName = picked.name,
      onMerge = {
        state.pickedSameFacility = null
        mergeActions.onMerge(item, picked)
      },
      onPickAnother = {
        state.pickedSameFacility = null
        state.linkPickerOpen = true
      },
      onKeepSeparate = {
        state.pickedSameFacility = null
        mergeActions.onKeepSeparate(item)
      },
      // 選ぶのをやめる（施設は付けない。ほかの編集はそのまま）。
      onDismiss = { state.pickedSameFacility = null },
      dismissLabel = "やめる",
    )
  }

  if (state.renameOpen) {
    PlaceNameDialog(
      place = item.place,
      currentName = state.name(item),
      // 名前もほかの欄と同じく「保存」で確定する。ダイアログは決めるだけ（→ docs/designs/ui-direction.md の「操作の確定のしかた」）。
      confirmLabel = "決める",
      onDismiss = { state.renameOpen = false },
      onConfirm = { name ->
        state.renameOpen = false
        state.setName(name)
      },
    )
  }

  if (state.mergePickerOpen && mergeActions != null) {
    PlaceMergePickerDialog(
      item = item,
      onFindCandidates = mergeActions.onFindMergeCandidates,
      onMerge = { other ->
        state.mergePickerOpen = false
        mergeActions.onMerge(item, other)
      },
      onDismiss = { state.mergePickerOpen = false },
    )
  }

  if (state.linkPickerOpen) {
    NearbyCandidatePickerDialog(
      latitude = item.place.latitude,
      longitude = item.place.longitude,
      reloadKey = item.place.id,
      title = "Google で情報を取得",
      currentLabel = "現在: ${item.displayName}",
      description = "登録された座標の近くの施設から選んで、この場所に施設情報（住所・カテゴリ・座標）を紐付けます。あなたが付けた名前は変わりません。",
      confirmLabel = "この施設を選ぶ",
      allowCustomName = false,
      onFetchCandidates = onFetchNearbyPois,
      onConfirm = { chosen, _ ->
        state.linkPickerOpen = false
        // 選んだ直後に、同じ施設をほかの場所がもう持っていないか確かめる（保存の後ではなく、ここで聞く）。
        // 持っていなければ、即保存せず「保存」で確定するため溜めるだけ。
        scope.launch {
          // 確かめられなかったら、選んだ施設を溜める（保存で断られれば、今までどおり「確認待ち」に残る）。
          val holder = chosen?.let { runCatching { mergeActions?.onFindSameFacility?.invoke(it.googlePlaceId, item) }.getOrNull() }
          if (holder != null) state.pickedSameFacility = holder else state.pendingLink = chosen
        }
      },
      onDismiss = { state.linkPickerOpen = false },
      onSearchPredictions = onSearchPredictions,
      onFetchPrediction = onFetchPrediction,
    )
  }
}

/** 見出しを押したときの読み上げ（経路の見出しと同じ言い方）。 */
internal fun renameLabel(name: String): String = if (name.isBlank()) "名前を付ける" else "名前を編集"

/** 溜めている「記録なしで行った」の一文（保存で確定することも添える）。 */
internal fun unrecordedVisitText(visit: UnrecordedVisit, today: LocalDate = LocalDate.now()): String {
  val day = visit.visitedOn?.let { DateFormatters.shortDate(it, today) } ?: "日付は分からない"
  return "記録なしで行った: $day（保存で確定）"
}

/**
 * 行きたいの切り替えの下に出す「行きたいで3回行った（最後は 10/2(金)）」。0 回なら null（出さない）。
 * 最後に行った日は日付のある回から（記録なしで日付が分からない回は使わない → adr/0064）。
 */
internal fun wishlistHistoryText(item: PlaceListItem): String? {
  if (item.fulfilledWishCount <= 0) return null
  val last = item.lastFulfilledAt?.let { "（最後は ${DateFormatters.shortDate(it)}）" } ?: ""
  return "行きたいで${item.fulfilledWishCount}回行った$last"
}
