package com.pathly.domain.place

/**
 * 行きたいの履歴の 1 回が、どこから生まれたか（→ adr/0064・adr/0082）。
 * 終わらせた立ち寄りを失ったら行きたいへ戻すのは、立ち寄りを指す [STOP] と [CHOSEN_STOP]（→ adr/0065・adr/0082）。
 *
 * @property byHand 場所の編集の「行った」で手で終えた回か。手で終えた最後の回は、履歴から行きたいに戻せる（→ adr/0082）。
 *   立ち寄りで自動に終わった回は戻せない（戻しても、同じ立ち寄りでまた終わる）。
 */
enum class WishFulfillmentSource(val byHand: Boolean) {
  /** 入れた後の立ち寄りが記録されて終わった。終わらせた立ち寄りを指す。 */
  STOP(byHand = false),

  /**
   * 場所の編集の「行った」で、その場所の立ち寄りを選んで終えた（入れる前の立ち寄り）。選んだ立ち寄りを指す。
   * [STOP] と違い、到着を入れた日時と比べない（入れる前に行った回を結び付けるため）。
   */
  CHOSEN_STOP(byHand = true),

  /** 記録の無い訪問を、場所の編集の「行った」の「記録なしで」で終えた。立ち寄りは指さない。 */
  UNRECORDED(byHand = true),
}
