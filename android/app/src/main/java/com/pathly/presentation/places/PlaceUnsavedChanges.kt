package com.pathly.presentation.places

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.pathly.domain.model.PlaceListItem
import com.pathly.presentation.common.UnsavedChangesDialog

/**
 * 場所の編集で、保存していない変更があるまま閉じようとしたときに聞く（→ docs/specs/places.md の「編集して保存する」）。
 * 登録のシートに入力したまま閉じようとしたときも、同じように聞く（［保存］の代わりに［登録］）。
 *
 * 開いている編集部が [AttachPlaceEditor] で自分を登録し、閉じる側（シート・画面）は閉じる前に [confirmLeave] を通す。
 * 聞いている間は [UnsavedPlaceChangesDialog] がダイアログを出す。
 */
@Stable
internal class PlaceUnsavedChanges {
  class Editor internal constructor(
    val hasChanges: () -> Boolean,
    // 保存する。書き終えたら（登録のように待たないものは、すぐ）保存できたかを渡す。
    val save: (onDone: (saved: Boolean) -> Unit) -> Unit,
    val discard: () -> Unit,
    // 登録前の場所（登録のシート）か。聞く文言と［保存］を［登録］に言い換える。
    val isNew: Boolean,
  )

  private class Request(val proceed: () -> Unit, val keep: () -> Unit)

  private var editor by mutableStateOf<Editor?>(null)
  private var request by mutableStateOf<Request?>(null)

  /** 開いている編集部に保存していない変更があるか。 */
  val hasChanges: Boolean get() = editor?.hasChanges?.invoke() == true

  /** 開いているのが登録のシートか（聞く文言を言い換える）。 */
  val isRegister: Boolean get() = editor?.isNew == true

  /** 聞いている最中か。 */
  val isAsking: Boolean get() = request != null

  /**
   * 閉じる操作 [proceed] を、保存していない変更があれば聞いてから、無ければすぐ行う。
   * ［編集を続ける］を選んだら [keep] を呼ぶ（閉じる操作が先に起きていたら、ここで元に戻す）。
   */
  fun confirmLeave(keep: () -> Unit = {}, proceed: () -> Unit) {
    if (hasChanges) request = Request(proceed, keep) else proceed()
  }

  /** 聞いているのをやめる（閉じる操作は行わない）。 */
  fun cancel() {
    request = null
  }

  internal fun attach(
    hasChanges: () -> Boolean,
    save: (onDone: (saved: Boolean) -> Unit) -> Unit,
    discard: () -> Unit,
    isNew: Boolean = false,
  ): Editor = Editor(hasChanges, save, discard, isNew).also { editor = it }

  /** [attached] を外す（入れ替わりで別の編集部が登録済みなら、そちらは残す）。 */
  internal fun detach(attached: Editor) {
    if (editor === attached) editor = null
  }

  /** ［保存］: 書き終えてから閉じる（先に閉じると書き込みが止まりうる）。保存できなかったら閉じずに編集に残る（下書きも残る）。 */
  internal fun onSave() {
    val r = request ?: return
    request = null
    val e = editor ?: return r.proceed()
    e.save { saved -> if (saved) r.proceed() }
  }

  internal fun onDiscard() = resolve { editor -> editor?.discard?.invoke() }

  internal fun onKeepEditing() {
    val r = request ?: return
    request = null
    r.keep()
  }

  private inline fun resolve(action: (Editor?) -> Unit) {
    val r = request ?: return
    request = null
    action(editor)
    r.proceed()
  }
}

@Composable
internal fun rememberPlaceUnsavedChanges(): PlaceUnsavedChanges = remember { PlaceUnsavedChanges() }

/** [item] の編集（[state]）を [unsaved] に登録する。編集部が画面から消えたら外す。 */
@Composable
internal fun AttachPlaceEditor(
  unsaved: PlaceUnsavedChanges,
  state: PlaceEditorState,
  item: PlaceListItem,
  onSave: PlaceSaveAction,
) {
  val currentItem by rememberUpdatedState(item)
  val currentOnSave by rememberUpdatedState(onSave)
  DisposableEffect(unsaved, state) {
    val attached = unsaved.attach(
      hasChanges = { state.hasChanges(currentItem) },
      save = { onDone -> state.save(currentItem, currentOnSave, onDone) },
      discard = state::discard,
    )
    onDispose { unsaved.detach(attached) }
  }
  SettlePlaceSave(state, item)
}

/** [unsaved] が聞いている間、「保存していない変更があります」を出す。 */
@Composable
internal fun UnsavedPlaceChangesDialog(unsaved: PlaceUnsavedChanges) {
  if (!unsaved.isAsking) return
  val register = unsaved.isRegister
  UnsavedChangesDialog(
    title = if (register) "登録していない入力があります" else "保存していない変更があります",
    message = if (register) "登録しないと、入力した内容は残りません。" else "保存しないと、今の変更は場所に入りません。",
    saveLabel = if (register) "登録" else "保存",
    onSave = unsaved::onSave,
    onDiscard = unsaved::onDiscard,
    onDismiss = unsaved::onKeepEditing,
  )
}
