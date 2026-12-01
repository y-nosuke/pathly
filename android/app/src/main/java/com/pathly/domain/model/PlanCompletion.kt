package com.pathly.domain.model

import java.time.LocalDate

/**
 * 記録を止めたときに「完了にしますか？」と聞くか（→ docs/specs/plans.md の「記録を止めたときに聞く」）。
 *
 * 結び付いた経路の記録がすべて止まった計画について、次のどれかに当たれば聞く。
 * 1. 計画していた場所をすべて訪れた（結び付いた経路を合わせて）
 * 2. 今日が計画の最後の日か、それより後
 * 3. 日付なしの計画
 *
 * 旅行の途中の夜（最後の日より前で、行っていない場所が残っている）には聞かない。
 */
object PlanCompletion {

  /**
   * [plan] を完了にするか聞くか。自動で旅行中の計画だけが対象（手で付けた完了・中止、もう自動で完了になったものは聞かない）。
   * [placeIdsOfItems] は場所の行が指す場所（行の順）、[visited] は行った場所。
   */
  fun shouldAsk(plan: Plan, placeIdsOfItems: List<Long>, visited: Set<Long>, today: LocalDate): Boolean {
    if (plan.status != PlanStatus.TRAVELING || plan.statusSetManually) return false
    val allVisited = placeIdsOfItems.isNotEmpty() && placeIdsOfItems.all { it in visited }
    val end = plan.endDate ?: return true
    return allVisited || !today.isBefore(end)
  }
}
