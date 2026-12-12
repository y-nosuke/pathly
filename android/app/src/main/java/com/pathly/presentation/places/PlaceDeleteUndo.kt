package com.pathly.presentation.places

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.pathly.domain.shared.UndoToken

/**
 * 場所を削除した直後の「まだ取り消せる」状態。[token] が増えるたびに一度だけ通知を出す。
 *
 * 場所の削除は確認ダイアログを出さず即時に行い、代わりにスナックバーの「取り消す」で戻す
 * （`docs/specs/screens.md`）。削除できる画面が場所詳細・記録画面・経路詳細に
 * 分かれている（場所詳細から消したときは場所一覧に戻って出す）ので、どの画面でも同じ出し方になるようここに集約する。
 */
data class PlaceDeleteUndo(
  val token: Int = 0,
  val name: String? = null,
  /** 削除ではなく「まとめる」だったときの、まとめた先の表示名（→ adr/0037）。削除なら null。 */
  val mergedInto: String? = null,
  /** 取り消しの控えの番号（`PlaceEditUseCase.undo` に渡す。もっと新しい控えができた後は、取り消しても何もしない）。 */
  val undoToken: UndoToken? = null,
) {
  /** 取り消すのが「まとめる」か（削除なら false）。 */
  val isMerge: Boolean get() = mergedInto != null

  /** 削除を1件控えた新しい状態を返す（ViewModel 側で `_uiState.update { it.copy(...) }` に使う）。 */
  fun deleted(name: String?, undoToken: UndoToken) = PlaceDeleteUndo(token = token + 1, name = name, undoToken = undoToken)

  /** 場所を [into] にまとめたことを1件控えた新しい状態を返す（取り消し方は削除と同じスナックバー）。 */
  fun merged(name: String?, into: String?, undoToken: UndoToken) = PlaceDeleteUndo(token = token + 1, name = name, mergedInto = into ?: "場所", undoToken = undoToken)

  /** 通知を出し終えた状態（＝出すものが無い）。同じ通知を画面に戻るたび出さないために使う。 */
  fun shown() = PlaceDeleteUndo()
}

/**
 * [undo] を監視して「取り消す」付きのスナックバーを出す。
 *
 * 出したら [onShown] で**消化する**。`LaunchedEffect` の「キーごとに1回」が効くのは composable が
 * composition に居る間だけで、タブを移って戻ると作り直されて同じトークンでもう一度走る。
 * トークンは ViewModel 側に残り続けるので、消化しないと何時間前の削除でも画面に戻るたびに出る。
 * 表示中に画面を離れた場合も消化したいので `finally` で呼ぶ（取り消しの控えは Unit of Work が
 * 別に持っているため、消化しても「取り消す」の動作自体には影響しない）。
 */
@Composable
fun PlaceDeleteUndoEffect(
  undo: PlaceDeleteUndo,
  snackbarHostState: SnackbarHostState,
  onUndo: (UndoToken) -> Unit,
  onShown: () -> Unit,
) {
  LaunchedEffect(undo.token) {
    // 初期値（まだ何も消していない）では出さない。
    if (undo.token == 0) return@LaunchedEffect
    try {
      val result = snackbarHostState.showSnackbar(
        message = if (undo.isMerge) {
          "「${undo.name ?: "場所"}」を「${undo.mergedInto}」にまとめました"
        } else {
          "「${undo.name ?: "場所"}」を削除しました"
        },
        actionLabel = "取り消す",
        duration = SnackbarDuration.Short,
      )
      if (result == SnackbarResult.ActionPerformed) undo.undoToken?.let(onUndo)
    } finally {
      onShown()
    }
  }
}
