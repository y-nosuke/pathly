package com.pathly.domain.query

import com.pathly.domain.plan.PlanStatus
import java.time.LocalDate
import java.time.ZoneId

/** 状態の決まり（→ docs/specs/plans.md の「状態の移り方」・adr/0060）。 */
object PlanStatusRules {

  /**
   * 「終わった」の並びに使う最後の日。日付ありなら計画の最後の日、日付なしなら結び付いた経路が始まった日のうち最後の日
   * （経路も無ければ null）。
   */
  fun lastDay(plan: PlanView, linked: List<TrackStart>, zone: ZoneId = ZoneId.systemDefault()): LocalDate? = plan.endDate ?: linked.maxOfOrNull { it.startTime.toInstant().atZone(zone).toLocalDate() }

  /**
   * 旅行の最後の日（完了の条件と、一覧の「日付が過ぎた」に使う）。日付ありなら計画の最後の日、日付なしなら
   * 結び付いた経路が始まったいちばん早い日を 1 日目として数えた最後の日（経路も無ければ null）。
   */
  fun tripLastDay(plan: PlanView, linked: List<TrackStart>, zone: ZoneId = ZoneId.systemDefault()): LocalDate? = plan.endDate ?: linked.minOfOrNull { it.startTime.toInstant().atZone(zone).toLocalDate() }?.plusDays((plan.dayCount - 1).toLong())

  /** 日付が過ぎたのに経路が無い計画（準備中のまま、一覧の「日付が過ぎた」と詳細の帯で知らせる）。 */
  fun isOverdue(plan: PlanView, today: LocalDate): Boolean = plan.status == PlanStatus.PLANNING && plan.endDate?.isBefore(today) == true

  /** 手で「完了にする」「中止にする」を出すか（準備中・旅行中のとき）。 */
  fun canFinishManually(plan: PlanView): Boolean = plan.status == PlanStatus.PLANNING || plan.status == PlanStatus.TRAVELING

  /** 「完了を取り消す」「中止を取り消す」を出すか（完了・中止はどれも手で付けたもの）。 */
  fun canUndoManually(plan: PlanView): Boolean = plan.status == PlanStatus.DONE || plan.status == PlanStatus.CANCELLED
}
