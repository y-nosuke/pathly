package com.pathly.domain.model

/**
 * 行きたいの履歴の 1 回が、どこから生まれたか（→ adr/0064）。
 * 立ち寄りが消えたときに行きたいへ戻すのは [STOP] だけ（→ adr/0065）。
 */
enum class WishFulfillmentSource {
  /** 入れた後の立ち寄りが記録されて終わった。終わらせた立ち寄りを指す。 */
  STOP,

  /** 記録の無い訪問を、場所の編集の「記録なしで行った」で終えた。立ち寄りは指さない。 */
  UNRECORDED,
}
