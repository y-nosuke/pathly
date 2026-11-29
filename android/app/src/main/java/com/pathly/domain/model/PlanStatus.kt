package com.pathly.domain.model

import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** 計画の状態（→ docs/specs/plans.md の「計画の状態」・adr/0054）。名前は DB の `plans.status` に入る。 */
enum class PlanStatus(val label: String) {
  /** まだ出掛けていない（保存した計画のはじめの状態）。 */
  PLANNING("準備中"),

  /** 経路が結び付いて、旅行の途中。 */
  TRAVELING("旅行中"),

  /** 行った（自動、または手で）。 */
  DONE("完了"),

  /** 行く予定だったが行かなかった（手で）。 */
  CANCELLED("中止"),
  ;

  companion object {
    /** 知らない値（先の版の書き出しなど）は準備中として扱う。 */
    fun of(name: String): PlanStatus = entries.firstOrNull { it.name == name } ?: PLANNING
  }
}

/** 状態が変わった理由（`plan_status_changes.reason`）。 */
enum class PlanStatusReason {
  /** 手で完了・中止にした。 */
  MANUAL,

  /** 手で付けた完了・中止を取り消した。 */
  UNDO,

  /** 経路を結び付けた。 */
  LINKED,

  /** 経路の結び付きを外した（付け替えで外れた元の計画も）。 */
  UNLINKED,

  /** 結び付いた経路を消した。 */
  TRACK_DELETED,

  /** 結び付いた経路の記録を止めた。 */
  RECORDING_STOPPED,

  /**
   * 結び付いた経路の記録を再開した。今のアプリでは、再開できるのは止まりきっていない（isActive のままの）経路だけで
   * 状態は旅行中のまま変わらないので、書くことはない（ADR-0054 の表に合わせて名前だけ持つ）。
   */
  RECORDING_RESUMED,

  /** 保存で日付・日数が変わった。 */
  DATES_CHANGED,

  /** 最後の日が過ぎた（アプリを開いたとき・計画を読むときに気付く）。 */
  DAY_PASSED,
  ;

  companion object {
    fun of(name: String): PlanStatusReason? = entries.firstOrNull { it.name == name }
  }
}

/** 理由付きの自動の版（`plan_versions.reason`。null は「保存」でできた版）。 */
enum class PlanVersionReason {
  /** 場所を手で消して、その場所の行が外れた。 */
  PLACE_DELETED,

  /** 場所を手でまとめて、行の場所が付け替わった。 */
  PLACE_MERGED,
}

/** 状態の決まり（→ docs/specs/plans.md の「状態の移り方」）。 */
object PlanStatusRules {

  /**
   * 最後の日。日付ありなら計画の最後の日、日付なしなら結び付いた経路が始まった日のうち最後の日（経路も無ければ null）。
   */
  fun lastDay(plan: Plan, linked: List<TrackStart>, zone: ZoneId = ZoneId.systemDefault()): LocalDate? = plan.endDate ?: linked.maxOfOrNull { it.startTime.toInstant().atZone(zone).toLocalDate() }

  /**
   * 手で完了・中止にしていない計画の自動の状態。次の順に当てはめて最初に当たったもの:
   * 経路が無い → 準備中、記録中の経路がある → 旅行中、最後の日が今日以降 → 旅行中、それ以外 → 完了。
   */
  fun autoStatus(plan: Plan, linked: List<TrackStart>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): PlanStatus = when {
    linked.isEmpty() -> PlanStatus.PLANNING
    linked.any { it.isActive } -> PlanStatus.TRAVELING
    !lastDay(plan, linked, zone)!!.isBefore(today) -> PlanStatus.TRAVELING
    else -> PlanStatus.DONE
  }

  /** 最後の日が過ぎた時刻（最後の日の翌日の 0:00）。 */
  fun dayPassedAt(lastDay: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Date = Date.from(lastDay.plusDays(1).atStartOfDay(zone).toInstant())

  /** 日付が過ぎたのに経路が無い計画（準備中のまま、一覧の「日付が過ぎた」と詳細の帯で知らせる）。 */
  fun isOverdue(plan: Plan, today: LocalDate): Boolean = plan.status == PlanStatus.PLANNING && plan.endDate?.isBefore(today) == true

  /** 手で「完了にする」「中止にする」を出すか（準備中・旅行中のとき）。 */
  fun canFinishManually(plan: Plan): Boolean = plan.status == PlanStatus.PLANNING || plan.status == PlanStatus.TRAVELING

  /** 「完了を取り消す」「中止を取り消す」を出すか（手で付けた完了・中止だけ。自動の完了は取り消せない）。 */
  fun canUndoManually(plan: Plan): Boolean = plan.statusSetManually && (plan.status == PlanStatus.DONE || plan.status == PlanStatus.CANCELLED)
}
