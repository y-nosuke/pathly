package com.pathly.domain.plan

import com.pathly.domain.shared.AggregateRepository
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId

/**
 * 計画の集約の Repository（読む・保存する・消すだけ → [AggregateRepository]）。実装は data（Room の `plans`・`plan_items`・`plan_tracks`）。
 *
 * **`plans`・`plan_items`・`plan_tracks` を書くのはここだけ**（場所をまとめる・消すの今の道は #367 で移す）。
 * 画面の読み出しは `com.pathly.domain.query.PlanQueries`。
 */
interface PlanRepository : AggregateRepository<PlanId, Plan>

/** 計画の下書きの集約の Repository（Room の `plan_drafts`）。 */
interface PlanDraftRepository : AggregateRepository<PlanDraftId, PlanDraft>
