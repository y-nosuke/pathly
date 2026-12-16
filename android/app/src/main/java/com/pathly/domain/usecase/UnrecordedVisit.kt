package com.pathly.domain.usecase

import java.time.LocalDate

/**
 * 記録の無い訪問で、いまの行きたいを「行った」として終えるときの中身（→ adr/0064）。
 * 場所の編集の「記録なしで行った」で選び、「保存」で確定する。
 *
 * @property visitedOn 行った日。分からなければ null（ずっと前に行った場所のため）。今日以前ならいつでもよい
 *   （行きたいに入れた日より前も選べる）。
 */
data class UnrecordedVisit(val visitedOn: LocalDate?)
