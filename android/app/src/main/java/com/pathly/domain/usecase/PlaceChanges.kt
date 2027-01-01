package com.pathly.domain.usecase

import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import kotlin.uuid.Uuid

/**
 * 場所の編集で変えたこと（[PlaceEditUseCase.saveEdits] に渡す → adr/0094）。**null の項目は触っていない**ので書かない
 * （編集している間にほかの画面で直された値を、古い値で上書きしない → adr/0066）。見せていた値との差分は、画面が取ってから渡す。
 */
data class PlaceChanges(
  /** 自分で付ける名前（空なら未命名に戻す）。 */
  val name: String? = null,
  /** メモ（空ならメモなし）。 */
  val note: String? = null,
  /** 手動の訪問済みの印を付ける・外す。「行った」と一緒には渡さない（印は「行った」が決める → [WishEdit.Fulfill]）。 */
  val visited: Boolean? = null,
  /** 紐付ける Google の施設。 */
  val link: PlaceSearchResult? = null,
  val wish: WishEdit? = null,
)

/**
 * 場所の編集で行きたいにすること。いまの行きたいを変えるものは、編集部が見せていた回（[round]）を持つ。
 * その回がもう今の回でなければ（その間に立ち寄りで終わった など）、終わった回・入れ直した回を書き換えない。
 */
sealed interface WishEdit {
  /** 行きたいに入れる（もう入っていれば何もしない）。 */
  data class Add(val priority: Priority) : WishEdit

  data class ChangePriority(val round: Uuid, val priority: Priority) : WishEdit

  /** 行かずにやめる（履歴には残らない）。 */
  data class Remove(val round: Uuid) : WishEdit

  /** 「行った」で終える（→ adr/0064・adr/0082）。[priority] は履歴に残す優先度（編集で直していればその値）。 */
  data class Fulfill(val round: Uuid, val priority: Priority, val visit: WishVisit) : WishEdit

  /**
   * 履歴の回 [round]（手で終えた最後の回）を取り消し、行きたいに戻す（履歴の「行きたいに戻す」→ adr/0082）。
   * [priority] は戻した行きたいの優先度（編集で直していればその値）。
   */
  data class Restore(val round: Uuid, val priority: Priority) : WishEdit
}
