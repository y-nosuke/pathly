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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.key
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pathly.R
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.query.undoableEntry
import com.pathly.domain.usecase.PlaceChanges
import com.pathly.domain.usecase.WishEdit
import com.pathly.domain.usecase.WishVisit
import com.pathly.presentation.common.NearbyCandidatePickerDialog
import com.pathly.presentation.common.SameFacilityDialog
import com.pathly.presentation.common.SheetFormLayout
import com.pathly.presentation.common.SheetHeader
import com.pathly.presentation.common.SheetTodoBanner
import com.pathly.presentation.plans.PlanRow
import com.pathly.ui.theme.PathlySpacing
import com.pathly.util.DateFormatters
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.uuid.Uuid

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
 * 場所の編集に並べる一覧（訪問・行きたいの履歴・計画）。DB から別々に届くので、揃ってから本文を出す（→ [rememberPlaceEditorLists]）。
 */
data class PlaceEditorLists(
  val visits: List<PlaceVisit> = emptyList(),
  val wishHistory: List<WishHistoryEntry> = emptyList(),
  val plans: List<PlanUsingPlace> = emptyList(),
)

/**
 * [placeId] の [PlaceEditorLists] を購読する。3 つとも届くまでは null（読み込み前と 0 件を分ける）。
 *
 * 空の一覧で本文を先に出すと、ほかの画面から戻ったときに短い本文の範囲へスクロールの位置が切り詰められ、
 * 後から一覧が届いても元に戻らない（#439）。null の間は本文の代わりに [PlaceEditorLoading] を出す。
 */
@Composable
internal fun rememberPlaceEditorLists(
  placeId: Uuid,
  onObserveVisits: (placeId: Uuid) -> Flow<List<PlaceVisit>>,
  onObserveWishHistory: (placeId: Uuid) -> Flow<List<WishHistoryEntry>>,
  onObservePlans: (placeId: Uuid) -> Flow<List<PlanUsingPlace>>,
): PlaceEditorLists? {
  // 購読先を替えても前の値は残るので、場所ごとに作り直す。
  return key(placeId) {
    val flow = remember { combine(onObserveVisits(placeId), onObserveWishHistory(placeId), onObservePlans(placeId), ::PlaceEditorLists) }
    flow.collectAsStateWithLifecycle(null).value
  }
}

/** 場所の編集の中身が揃うまで、本文の代わりに出す。 */
@Composable
internal fun PlaceEditorLoading() {
  Box(modifier = Modifier.fillMaxWidth().padding(PathlySpacing.xxl), contentAlignment = Alignment.Center) {
    CircularProgressIndicator()
  }
}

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
  var pendingLink: PlaceSearchResult?
    get() = pendingLinkState
    set(value) {
      // 選ぶのはほかの欄の編集と同じ（書いている間は受け付けない・戻りを待つ間なら待つのをやめる）。取り消す（null）はいつでも。
      if (value != null && !beginEdit()) return
      pendingLinkState = value
    }
  private var pendingLinkState by mutableStateOf<PlaceSearchResult?>(null)

  /**
   * 選んだ施設の紐付けを、同じ施設の相手がいて断られた直後か。相手が「確認待ち」として場所に出たら、その場でダイアログを出すため
   * （保存の結果は先に届き、確認待ちは購読している場所の変化で後から届く）。
   */
  var awaitingLinkResult by mutableStateOf(false)

  // 名前も含めて、編集は「保存」でまとめて確定する（何が未保存かを一目で分かるように）。保存していない値（下書き）だけを持ち、
  // null は保存済みのまま（触っていない項目は、ほかの画面で直された値を追いかける → adr/0066）。
  // 本文の外（画面）に置くので、場所詳細で別のシートが出て本文が引っ込んでも消えない。
  private var nameEdit by mutableStateOf<String?>(null)
  private var noteEdit by mutableStateOf<String?>(null)
  private var visitedEdit by mutableStateOf<Boolean?>(null)

  // 行きたい・優先度は行きたいの行（wishlistId）ごとに覚える。行きたいを外した・行って終わった（行が変わった）ら保存済みに戻す。
  private var wishlistEdit by mutableStateOf<Boolean?>(null)
  private var priorityEdit by mutableStateOf<Priority?>(null)
  private var editedWishlistId by mutableStateOf<Uuid?>(null)

  /** 「行った」のダイアログ（立ち寄りか、記録なしで行った日を選ぶ）の開閉。 */
  var wishVisitDialogOpen by mutableStateOf(false)

  // 「行った」（→ adr/0064・adr/0082）。保存で確定するまでここに溜める。どの行きたいを終えるかで覚え、
  // その行きたいが無くなったら（保存した・ほかで終わった）溜めていないことになる。
  // 選んだ立ち寄りがあればそれ、無ければ記録なしで行った日（epochDay。null は分からない）。
  private var visitWishlistId by mutableStateOf<Uuid?>(null)
  private var visitStopId by mutableStateOf<Uuid?>(null)
  private var visitEpochDay by mutableStateOf<Long?>(null)

  // 「行きたいに戻す」（→ adr/0082）。履歴の回（手で終えた最後の回）と、その回の優先度（戻すとこの優先度で見せる）。
  // 保存で確定するまでここに溜める。いま行きたいでないときだけ効く（その間にほかで入れ直したら溜めていないことになる）。
  private var undoFulfillmentId by mutableStateOf<Uuid?>(null)
  private var undoPriority by mutableStateOf<Priority?>(null)

  // ---- 保存の段階（→ adr/0066） ----
  // 保存を押してから、保存した値が DB から戻ってくるまでは、押したときの値（[shownWhileSaving]）を全項目そのまま見せる。
  // 戻る前の古い値が一瞬見える（記録なしで行ったを保存すると「行きたい」が一瞬付く など）のを防ぐため。

  /** 保存を押してから、保存した値が DB から戻るまでの間に見せる値（それ以外は null）。 */
  private var shownWhileSaving by mutableStateOf<PlaceEdits?>(null)

  /** 書き込んでいる最中か（［保存］を「保存中…」にして押せなくする）。 */
  var isSaving by mutableStateOf(false)
    private set

  // 書き終えた後、戻りを待ち始めてから最初に見た場所。保存した値が入っていないまま、これから変わったら
  // （同じ時にほかで直された）、待つのをやめて DB の値に任せる（いつまでも押したときの値を見せ続けないように）。
  // 比べるのは編集できる項目だけ（記録中の立ち寄りの数などが変わっただけで、待つのをやめないように）。
  private var settleFirstSeen: List<Any?>? = null

  /** 自分で付ける名前（保存していない名前があればそれ。空は名前なし）。 */
  fun name(item: PlaceListItem): String = shownWhileSaving?.name ?: nameEdit ?: item.place.name.orEmpty()

  /** 見出しに出す名前。保存していない名前もすぐ見出しに出す（空なら Google の名前などに戻した姿）。 */
  fun displayName(item: PlaceListItem): String = item.place.copy(name = name(item).trim().ifEmpty { null }).displayName

  fun note(item: PlaceListItem): String = shownWhileSaving?.note ?: noteEdit ?: item.note.orEmpty()

  // 行ったなら、保存すると行きたいは外れ、訪問済みになる。保存の前からその姿で見せる。
  fun visited(item: PlaceListItem): Boolean = shownWhileSaving?.visited ?: (wishVisit(item) != null || (visitedEdit ?: item.isManuallyVisited))

  // 行きたいに戻すなら、保存すると行きたいになる（その回の優先度で）。保存の前からその姿で見せる。
  fun wishlist(item: PlaceListItem): Boolean = shownWhileSaving?.wishlist
    ?: (
      undoFulfillment(item) != null ||
        (wishVisit(item) == null && (wishlistEdit?.takeIf { editedWishlistId == item.wishlistId } ?: item.isWishlisted))
      )
  fun priority(item: PlaceListItem): Priority = shownWhileSaving?.priority
    ?: priorityEdit?.takeIf { editedWishlistId == item.wishlistId }
    ?: undoFulfillment(item)?.let { undoPriority }
    ?: savedPriority(item)

  /** 溜めている「行った」（無ければ null）。 */
  fun wishVisit(item: PlaceListItem): WishVisit? {
    shownWhileSaving?.let { return it.wishVisit }
    val wishlistId = visitWishlistId ?: return null
    if (wishlistId != item.wishlistId) return null
    return visitStopId?.let(WishVisit::AtStop) ?: WishVisit.Unrecorded(visitEpochDay?.let(LocalDate::ofEpochDay))
  }

  /** 「行った」を溜める。[visit] が null か、いま行きたいでなければ溜めない（溜めていたのも消す）。 */
  fun setWishVisit(item: PlaceListItem, visit: WishVisit?) {
    if (!beginEdit()) return
    if (visit == null || item.wishlistId == null) {
      clearWishVisit()
      return
    }
    visitWishlistId = item.wishlistId
    visitStopId = (visit as? WishVisit.AtStop)?.stopId
    visitEpochDay = (visit as? WishVisit.Unrecorded)?.visitedOn?.toEpochDay()
  }

  private fun clearWishVisit() {
    visitWishlistId = null
    visitStopId = null
    visitEpochDay = null
  }

  /** 溜めている「行きたいに戻す」の回（無ければ null）。 */
  fun undoFulfillment(item: PlaceListItem): Uuid? {
    shownWhileSaving?.let { return it.undoFulfillmentId }
    return undoFulfillmentId?.takeIf { item.wishlistId == null }
  }

  /** 「行きたいに戻す」を溜める。[entry] が null か、いま行きたいなら溜めない（溜めていたのも消す）。 */
  fun setUndoFulfillment(item: PlaceListItem, entry: WishHistoryEntry?) {
    if (!beginEdit()) return
    if (entry == null || item.wishlistId != null) {
      clearUndoFulfillment()
      return
    }
    // 行きたい・優先度は、戻す回の姿から見せ直す。
    keyWishlistEdits(item)
    wishlistEdit = null
    priorityEdit = null
    undoFulfillmentId = entry.id
    undoPriority = entry.priority
  }

  private fun clearUndoFulfillment() {
    undoFulfillmentId = null
    undoPriority = null
  }

  fun setName(value: String) {
    if (beginEdit()) nameEdit = value
  }

  fun setNote(value: String) {
    if (beginEdit()) noteEdit = value
  }

  fun setVisited(value: Boolean) {
    if (beginEdit()) visitedEdit = value
  }

  fun setWishlist(item: PlaceListItem, value: Boolean) {
    if (!beginEdit()) return
    // 行ったのを溜めているときに行きたいを入れ直したら、行ったのはやめる。行きたいに戻すのを溜めているときに外したら、戻すのはやめる。
    if (value) setWishVisit(item, null) else clearUndoFulfillment()
    keyWishlistEdits(item)
    wishlistEdit = value
  }

  fun setPriority(item: PlaceListItem, value: Priority) {
    if (!beginEdit()) return
    keyWishlistEdits(item)
    priorityEdit = value
  }

  /**
   * 編集を始めてよいか。書き込んでいる最中は受け付けない（書き終えると下書きを作り直すので、その間の編集は消えてしまう）。
   * 保存した値の戻りを待っている間に編集を始めたら、待つのをやめて DB の値から編集する。
   */
  private fun beginEdit(): Boolean {
    if (isSaving) return false
    endSettling()
    return true
  }

  private fun endSettling() {
    shownWhileSaving = null
    settleFirstSeen = null
  }

  private fun keyWishlistEdits(item: PlaceListItem) {
    if (editedWishlistId == item.wishlistId) return
    wishlistEdit = null
    priorityEdit = null
    editedWishlistId = item.wishlistId
  }

  /** 保存していない変更があるか（「保存」を押せるか・閉じるときに聞くか）。 */
  fun hasChanges(item: PlaceListItem): Boolean {
    // 保存を押した後（書いている間・戻りを待つ間）は、変更は保存に渡してある。
    if (shownWhileSaving != null) return false
    val wishlist = wishlist(item)
    return name(item).trim() != item.place.name.orEmpty().trim() ||
      note(item).trim() != item.note.orEmpty().trim() ||
      wishlist != item.isWishlisted ||
      (wishlist && priority(item) != savedPriority(item)) ||
      (item.visitCount == 0 && visited(item) != item.isManuallyVisited) ||
      wishVisit(item) != null ||
      undoFulfillment(item) != null ||
      pendingLink != null
  }

  /**
   * 今の編集を [onSave] で保存する（→ adr/0066）。書き終えたら [onDone] に保存できたかを渡す。
   *
   * 書いている間も、書き終えて保存した値が DB から戻るまでも、押したときの値を見せ続ける（[settle] が戻りを見て終える）。
   * 保存できたら下書きを捨て、できなかったら下書きを残す（もう一度保存できる）。
   */
  fun save(item: PlaceListItem, onSave: PlaceSaveAction, onDone: (saved: Boolean) -> Unit = {}) {
    if (isSaving) return
    val edits = PlaceEdits(name(item).trim(), note(item), wishlist(item), priority(item), visited(item), pendingLink, wishVisit(item), undoFulfillment(item))
    shownWhileSaving = edits
    settleFirstSeen = null
    isSaving = true
    onSave(edits) { outcome ->
      isSaving = false
      if (outcome == PlaceSaveOutcome.Failed) {
        endSettling()
      } else {
        // 下書きは保存に入った。保存した値が戻るまでは [shownWhileSaving] を見せる。
        clearDraft()
        if (outcome == PlaceSaveOutcome.LinkRefused) awaitingLinkResult = true
        // 行きたいにはならずに終わったので、行きたいでない姿で戻りを待つ（待つ値が来ないまま見せ続けないように）。
        if (outcome == PlaceSaveOutcome.FulfilledAgain) shownWhileSaving = edits.copy(wishlist = false, undoFulfillmentId = null)
      }
      onDone(outcome != PlaceSaveOutcome.Failed)
    }
  }

  /**
   * 購読している場所 [item] が変わるたびに呼ぶ。保存した値が戻ってきたら、押したときの値を見せるのをやめる。
   * 戻らないまま値が変わったら（同じ時にほかで直された）、そこで待つのをやめて DB の値に任せる。
   */
  internal fun settle(item: PlaceListItem) {
    val edits = shownWhileSaving ?: return
    if (isSaving) return
    val firstSeen = settleFirstSeen
    val editable = editableValues(item)
    when {
      edits.isReflectedIn(item) -> endSettling()
      firstSeen == null -> settleFirstSeen = editable
      firstSeen != editable -> endSettling()
    }
  }

  /** 保存していない変更を捨てて、保存済みの値に戻す。 */
  fun discard() {
    if (isSaving) return
    endSettling()
    clearDraft()
  }

  private fun clearDraft() {
    nameEdit = null
    noteEdit = null
    visitedEdit = null
    wishlistEdit = null
    priorityEdit = null
    editedWishlistId = null
    pendingLink = null
    clearWishVisit()
    clearUndoFulfillment()
  }

  private fun editableValues(item: PlaceListItem): List<Any?> = listOf(item.place.name, item.note, item.wishlistId, item.priority, item.markedVisitedAt, item.visitCount)

  private fun savedPriority(item: PlaceListItem): Priority = item.priority ?: Priority.MEDIUM

  companion object {
    /**
     * 保存していない値（名前・メモ・訪問済み・行きたい・優先度・行った・選んだ施設）を、画面を作り直しても残す（ほかの画面へ進んで戻る・タブを移る）。
     * 聞かずに捨てないため。開いているダイアログは残さない。
     */
    val Saver: Saver<PlaceEditorState, Any> = listSaver(
      save = {
        listOf(
          it.nameEdit,
          it.noteEdit,
          it.visitedEdit,
          it.wishlistEdit,
          it.priorityEdit?.name,
          // id は Bundle に入らないので文字列で持つ。
          it.editedWishlistId?.toString(),
          it.visitWishlistId?.toString(),
          it.visitStopId?.toString(),
          it.visitEpochDay,
          it.undoFulfillmentId?.toString(),
          it.undoPriority?.name,
          // 選んだ施設（[pendingLink]）は、Bundle に入る値に分けて持つ。
          it.pendingLink?.googlePlaceId,
          it.pendingLink?.name,
          it.pendingLink?.address,
          it.pendingLink?.category?.code,
          it.pendingLink?.category?.displayName,
          it.pendingLink?.latitude,
          it.pendingLink?.longitude,
        )
      },
      restore = { v ->
        PlaceEditorState(initiallyOpenLinkPicker = false).apply {
          nameEdit = v[0] as String?
          noteEdit = v[1] as String?
          visitedEdit = v[2] as Boolean?
          wishlistEdit = v[3] as Boolean?
          priorityEdit = (v[4] as String?)?.let(Priority::valueOf)
          editedWishlistId = (v[5] as String?)?.let(Uuid::parse)
          visitWishlistId = (v[6] as String?)?.let(Uuid::parse)
          visitStopId = (v[7] as String?)?.let(Uuid::parse)
          visitEpochDay = v[8] as Long?
          undoFulfillmentId = (v[9] as String?)?.let(Uuid::parse)
          undoPriority = (v[10] as String?)?.let(Priority::valueOf)
          pendingLinkState = (v[11] as String?)?.let { googlePlaceId ->
            PlaceSearchResult(
              googlePlaceId = googlePlaceId,
              name = v[12] as String?,
              address = v[13] as String?,
              category = (v[14] as String?)?.let { PlaceCategory(it, v[15] as String?) },
              latitude = v[16] as Double,
              longitude = v[17] as Double,
            )
          }
        }
      },
    )
  }
}

/** 場所の編集で保存する値（全項目の写し。名前は前後の空白を落としたもの）。 */
data class PlaceEdits(
  val name: String,
  val note: String,
  val wishlist: Boolean,
  val priority: Priority,
  val visited: Boolean,
  /** 紐付ける施設（無ければ null）。 */
  val link: PlaceSearchResult? = null,
  /** 行った（無ければ null → adr/0064・adr/0082）。 */
  val wishVisit: WishVisit? = null,
  /** 行きたいに戻す履歴の回（無ければ null → adr/0082）。 */
  val undoFulfillmentId: Uuid? = null,
) {
  /**
   * 保存した後の場所 [item] に、この値が入っているか（保存した値が DB から戻ってきたか）。
   * 紐付ける施設は見ない（同じ施設の相手がいると断られ、入らないことがある）。
   */
  internal fun isReflectedIn(item: PlaceListItem): Boolean = name.trim().ifEmpty { null } == item.place.name?.trim()?.ifEmpty { null } &&
    note.trim().ifEmpty { null } == item.note?.trim()?.ifEmpty { null } &&
    wishlist == item.isWishlisted &&
    (!wishlist || priority == item.priority) &&
    // 立ち寄りの記録があれば、それ自体で訪問済み（手の印は見ない）。
    (item.visitCount > 0 || visited == item.isManuallyVisited)

  /**
   * 見せていた保存済みの値 [item] から変えたこと（保存に渡す → adr/0094）。違う項目だけを入れる
   * （触っていない項目は [item] と同じ値なので、編集している間にほかの画面で直された値を上書きしない）。
   */
  internal fun changesFrom(item: PlaceListItem): PlaceChanges = PlaceChanges(
    name = name.takeIf { it.trim() != item.place.name.orEmpty().trim() },
    note = note.takeIf { it.trim() != item.note.orEmpty().trim() },
    // 立ち寄りの記録があれば、それ自体で訪問済み（手の印は見ない）。「行った」のときの印は、「行った」が決める。
    visited = visited.takeIf { wishChangeFrom(item) !is WishEdit.Fulfill && item.visitCount == 0 && it != item.isManuallyVisited },
    link = link,
    wish = wishChangeFrom(item),
  )

  private fun wishChangeFrom(item: PlaceListItem): WishEdit? {
    val round = item.wishlistId
    return if (round == null) {
      when {
        undoFulfillmentId != null -> WishEdit.Restore(undoFulfillmentId, priority)
        wishlist -> WishEdit.Add(priority)
        else -> null
      }
    } else {
      when {
        wishVisit != null -> WishEdit.Fulfill(round, priority, wishVisit)
        !wishlist -> WishEdit.Remove(round)
        priority != item.priority -> WishEdit.ChangePriority(round, priority)
        else -> null
      }
    }
  }
}

/** 場所の編集を保存した結果。 */
enum class PlaceSaveOutcome {
  /** 全部保存した。 */
  Saved,

  /** 施設の紐付けだけ、同じ施設の場所がもうあって断られた（ほかは保存した → adr/0037）。 */
  LinkRefused,

  /** 全部保存した。行きたいに戻したが、入れた後の立ち寄りがもうあり、改めて「行った」になった（→ adr/0082）。 */
  FulfilledAgain,

  /** 保存できなかった（どの項目も入っていない）。 */
  Failed,
}

/** 場所の編集の保存。書き終えたら（失敗も）[onDone] に結果を渡す。 */
internal typealias PlaceSaveAction = (edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) -> Unit

/** 保存した値が DB から戻ってきたかを、場所 [item] が変わるたびに [state] に見せる（→ [PlaceEditorState.settle]）。 */
@Composable
internal fun SettlePlaceSave(state: PlaceEditorState, item: PlaceListItem) {
  LaunchedEffect(state, item, state.isSaving) { state.settle(item) }
}

/** [PlaceEditorState] を場所ごとに作る（別の場所に切り替わったら作り直す。保存していない値は画面を作り直しても残す）。 */
@Composable
internal fun rememberPlaceEditorState(placeId: Uuid, initiallyOpenLinkPicker: Boolean = false): PlaceEditorState = rememberSaveable(placeId, saver = PlaceEditorState.Saver) { PlaceEditorState(initiallyOpenLinkPicker) }

/**
 * **登録済みの場所を編集する唯一の本体。**
 *
 * 入口は2つある（場所一覧から選ぶ／地図上のマーカーをタップする）が、出てくる中身と
 * できることはこれ1つに統一する。入口ごとに機能が違うと、どちらから開いたかを覚えていないと
 * 何ができるか分からなくなるため（以前は地図側に Google 紐付け・訪問履歴・削除が無かった）。
 *
 * [FloatingSheet][com.pathly.presentation.common.FloatingSheet] の content に置く。並びは段（→ docs/designs/ui-direction.md）に沿う:
 * 見出しの行（[showHeader]。名前と ⋮）→ 本文（確認待ち → 主役: 行きたい・優先度・訪問済み・メモ →
 * 脇役: 業種・住所・Google マップで開く → この場所を入れた計画 → 訪問履歴）→ 下端に固定する操作の行（閉じる・立ち寄りに追加・保存）。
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
  onOpenTrack: (trackId: Uuid) -> Unit,
  // 計画の行から、その計画の詳細を開く（一度も保存していない計画は planId が 0 で、draftId の下書き）。
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit,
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
  wishHistory: List<WishHistoryEntry> = emptyList(),
  // この場所を入れた計画（並べ終えたもの）。⋮ の「N 件の計画から外れます」もこの件数で出す。
  plans: List<PlanUsingPlace> = emptyList(),
) {
  val context = LocalContext.current
  var wishHistoryOpen by rememberSaveable(item.place.id) { mutableStateOf(false) }

  // 編集（名前も）は [state] に溜め、「保存」でまとめて確定する。
  val hasChanges = state.hasChanges(item)
  SettlePlaceSave(state, item)

  if (showHeader) {
    PlaceEditorHeader(
      title = state.displayName(item),
      onTitleClick = { state.renameOpen = true },
      titleClickLabel = renameLabel(state.name(item)),
    ) { close ->
      PlaceEditorMenuItems(item = item, state = state, canMerge = mergeActions != null, planCount = plans.size, onDelete = onDelete, close = close)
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
        enabled = hasChanges && !state.isSaving,
        modifier = Modifier.testTag("placeSave"),
      ) {
        Text(if (state.isSaving) "保存中…" else "保存")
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
      wishlistFulfilled = item.fulfilledWishCount > 0 || state.wishVisit(item) != null,
      onWishlistHistoryClick = if (wishHistory.isNotEmpty()) {
        { wishHistoryOpen = true }
      } else {
        null
      },
      // 保存済みの行きたいがあり、行きたいのままのときだけ「行った」を出す（→ adr/0064・adr/0082）。
      onWishVisit = if (item.wishlistId != null) {
        { state.wishVisitDialogOpen = true }
      } else {
        null
      },
      pendingWish = state.wishVisit(item)?.let { wishVisitText(it, visits) }
        ?: state.undoFulfillment(item)?.let { id -> undoFulfillmentText(wishHistory.firstOrNull { it.id == id }) },
      onCancelPendingWish = {
        state.setWishVisit(item, null)
        state.setUndoFulfillment(item, null)
      },
      // 立ち寄り記録がある場所は自動で訪問済み（切替不可・件数を表示）。無ければ手動トグル。
      // 訪問済みは行きたいとは別の軸なので、行きたい行の有無ではなく場所そのものに紐付けて覚える。
      visitedContent = if (item.visitCount > 0) {
        { VisitedByStopsChip(item.visitCount) }
      } else {
        // 行ったのを溜めている間は、保存で訪問済みになるので切り替えさせない。
        { VisitedToggle(state.visited(item), enabled = state.wishVisit(item) == null, onVisitedChange = state::setVisited) }
      },
    )

    // 計画は数件で、お出掛けは訪問のたびに増えるので、計画を上に置く（下だと埋もれる）。
    if (plans.isNotEmpty()) {
      PlaceEditorSectionTitle("この場所を入れた計画（${plans.size}件）")
      plans.forEach { (summary, days) ->
        PlanRow(
          summary = summary,
          onClick = { onOpenPlan(summary.plan.id, summary.draftId) },
          daysOfPlace = days,
          horizontalPadding = 0.dp,
        )
      }
    }

    if (visits.isNotEmpty()) {
      PlaceEditorSectionTitle("この場所を含むお出掛け（${visits.size}件）")
      visits.forEach { visit ->
        VisitRow(visit = visit, onClick = { onOpenTrack(visit.trackId) })
        HorizontalDivider()
      }
    }
  }

  // 「行った」は本文の中の入口から開くので、本文（訪問の一覧と履歴を持つ）に置く。
  if (state.wishVisitDialogOpen) {
    WishVisitDialog(
      visits = visits,
      usedStopIds = wishHistory.mapNotNullTo(mutableSetOf()) { it.stopId },
      onDecide = { visit ->
        state.wishVisitDialogOpen = false
        state.setWishVisit(item, visit)
      },
      onDismiss = { state.wishVisitDialogOpen = false },
    )
  }

  if (wishHistoryOpen) {
    WishHistoryDialog(
      history = wishHistory,
      onOpenTrack = { trackId ->
        wishHistoryOpen = false
        onOpenTrack(trackId)
      },
      onDismiss = { wishHistoryOpen = false },
      // 戻せるのは、いま行きたいでないときだけ（行きたいは場所に 1 つきり）。もう溜めていれば出さない。
      undoableId = wishHistory.undoableEntry()?.id?.takeIf { item.wishlistId == null && state.undoFulfillment(item) == null },
      onUndo = { fulfillmentId ->
        // 溜めるだけで、入るのは保存で（ほかの編集と同じ）。行きたいの姿が変わるので、一覧は閉じて編集部で見せる。
        wishHistoryOpen = false
        state.setUndoFulfillment(item, wishHistory.firstOrNull { it.id == fulfillmentId })
      },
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

/** 編集の欄の下に並べる一覧の見出し（計画・お出掛け）。上に区切り線を引く。 */
@Composable
private fun PlaceEditorSectionTitle(text: String) {
  Spacer(modifier = Modifier.height(PathlySpacing.lg))
  HorizontalDivider()
  Spacer(modifier = Modifier.height(PathlySpacing.md))
  Text(
    text = text,
    style = MaterialTheme.typography.titleSmall,
    fontWeight = FontWeight.Bold,
  )
  Spacer(modifier = Modifier.height(PathlySpacing.xs))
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
 *
 * @param planCount この場所を入れた計画の数（本文の「この場所を入れた計画（N件）」と同じ数。消すとその計画から外れる）。
 */
@Composable
internal fun ColumnScope.PlaceEditorMenuItems(
  item: PlaceListItem,
  state: PlaceEditorState,
  canMerge: Boolean,
  planCount: Int,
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
        } else if (planCount > 0) {
          // 消すと計画の行も消える（取り消しで戻る → adr/0050）。
          Text(
            text = "$planCount 件の計画から外れます",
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
  // 施設の紐付けが同じ施設の相手がいて断られたら、相手が確認待ちとして出たところで確認を出す
  // （選んだ直後にも確かめるので、ふつうは起きない。確かめた後に別の所で同じ施設が付いたときの受け皿）。
  LaunchedEffect(item.sameFacility, state.awaitingLinkResult) {
    if (state.awaitingLinkResult && item.sameFacility != null) {
      state.sameFacilityDialogOpen = true
      state.awaitingLinkResult = false
    }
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
      onFetchCandidates = onFetchNearbyPois,
      onConfirm = { chosen ->
        state.linkPickerOpen = false
        // 選んだ直後に、同じ施設をほかの場所がもう持っていないか確かめる（保存の後ではなく、ここで聞く）。
        // 持っていなければ、即保存せず「保存」で確定するため溜めるだけ。
        scope.launch {
          // 確かめられなかったら、選んだ施設を溜める（保存で断られれば、今までどおり「確認待ち」に残る）。
          val holder = runCatching { mergeActions?.onFindSameFacility?.invoke(chosen.googlePlaceId, item) }.getOrNull()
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

/** 溜めている「行きたいに戻す」の一文（どの回を戻すか。[entry] が見つからなければ回を書かない → adr/0082）。 */
internal fun undoFulfillmentText(entry: WishHistoryEntry?, today: LocalDate = LocalDate.now()): String {
  val round = entry?.let { ": ${wishHistoryDate(it, today)} ${wishHistoryLabel(it)}" } ?: ""
  return "行きたいに戻す$round（保存で確定）"
}

/**
 * 溜めている「行った」の一文（保存で確定することも添える）。立ち寄りを選んだなら「行った: 11/29(土) 浦安ドライブ」、
 * 記録なしなら「記録なしで行った: 12/6(土)」。選んだ立ち寄りが [visits] に無い（その間に消えた）ときは「選んだ立ち寄り」とだけ出す。
 */
internal fun wishVisitText(visit: WishVisit, visits: List<PlaceVisit>, today: LocalDate = LocalDate.now()): String = when (visit) {
  is WishVisit.AtStop -> {
    val stop = visits.firstOrNull { it.stopId == visit.stopId }?.let { wishVisitStopLabel(it, today) } ?: "選んだ立ち寄り"
    "行った: $stop（保存で確定）"
  }

  is WishVisit.Unrecorded -> {
    val day = visit.visitedOn?.let { DateFormatters.shortDate(it, today) } ?: "日付は分からない"
    "記録なしで行った: $day（保存で確定）"
  }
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
