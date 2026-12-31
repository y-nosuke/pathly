package com.pathly.domain.plan

/** 計画の状態（→ docs/specs/plans.md の「計画の状態」・adr/0054）。名前は DB の `plans.status` に入る。 */
enum class PlanStatus(val label: String) {
  /** まだ出掛けていない（保存した計画のはじめの状態）。 */
  PLANNING("準備中"),

  /** 経路が結び付いて、旅行の途中。 */
  TRAVELING("旅行中"),

  /** 行った（手で。条件に当たれば聞く → adr/0060）。 */
  DONE("完了"),

  /** 行く予定だったが行かなかった（手で）。 */
  CANCELLED("中止"),
  ;

  /** 手で「完了にする」「中止にする」ができるか（準備中・旅行中のとき）。 */
  val canFinishManually: Boolean get() = this == PLANNING || this == TRAVELING

  /** 手で付けた完了・中止を取り消せるか（完了・中止はどれも手で付けたもの）。 */
  val canUndoManually: Boolean get() = this == DONE || this == CANCELLED

  companion object {
    /** 知らない値（先の版の書き出しなど）は準備中として扱う。 */
    fun of(name: String): PlanStatus = entries.firstOrNull { it.name == name } ?: PLANNING

    /**
     * 完了・中止にしていない計画の自動の状態: 経路が無ければ準備中、あれば旅行中。
     * 完了は自動では付けない（条件に当たれば聞く → `PlanCompletion`）。日付や時間の経過では変わらない。
     */
    fun auto(hasLinkedTracks: Boolean): PlanStatus = if (hasLinkedTracks) TRAVELING else PLANNING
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

  /** 結び付いた経路の記録を止めた（adr/0060 より前の版で残った履歴を出すためだけに持つ。今は書かない）。 */
  RECORDING_STOPPED,

  /** 結び付いた経路の記録を再開した（ADR-0054 の表に合わせて名前だけ持つ。書くことはない）。 */
  RECORDING_RESUMED,

  /** 保存で日付・日数が変わった（adr/0060 より前の版で残った履歴を出すためだけに持つ。今は書かない）。 */
  DATES_CHANGED,

  /** 最後の日が過ぎて自動で完了になった（adr/0060 より前の版で残った履歴を出すためだけに持つ。今は書かない）。 */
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
