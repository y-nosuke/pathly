package com.pathly.domain.usecase

import java.time.LocalDate
import kotlin.uuid.Uuid

/**
 * 場所の編集の「行った」で、いまの行きたいを「行った」として終えるときの中身。
 * 「行った」で選び、「保存」で確定する。
 */
sealed interface WishVisit {
  /**
   * その場所の立ち寄りを選んで結び付ける（→ adr/0081）。行った日時はその到着。入れる前の立ち寄りも選べる。
   *
   * @property stopId 選んだ立ち寄り。
   */
  data class AtStop(val stopId: Uuid) : WishVisit

  /**
   * 記録の無い訪問（→ adr/0064）。
   *
   * @property visitedOn 行った日。分からなければ null（ずっと前に行った場所のため）。今日以前ならいつでもよい
   *   （行きたいに入れた日より前も選べる）。
   */
  data class Unrecorded(val visitedOn: LocalDate?) : WishVisit
}
