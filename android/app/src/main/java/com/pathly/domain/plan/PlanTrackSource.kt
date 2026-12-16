package com.pathly.domain.plan

/** 経路を計画に結び付けた方法（→ docs/specs/plans.md の「結び付いた経路」）。 */
enum class PlanTrackSource {
  /** 記録を始めたときに、今日の計画から選んだ。計画の日付を変えて範囲から外れたら外れる。 */
  START,

  /** 計画の詳細の「経路を結び付ける」で選んだ。日付を変えても残る。 */
  MANUAL,
}
