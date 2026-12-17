package com.pathly.domain.query

import com.pathly.domain.plan.PlanStatus
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

/**
 * 完了の条件（→ docs/specs/plans.md の「完了にするか聞く」・adr/0060）。完了は自動では付けず、条件に当たれば聞く。
 *
 * 1. 計画していた場所をすべて訪れた（結び付いた経路を合わせて。場所の行が無ければ、すべて訪れたとみなす）
 * 2. 今日が旅行の最後の日か、それより後（日付なしの計画は、結び付いた経路が始まったいちばん早い日を 1 日目として数える）
 *
 * @property allVisited 1 に当たる。
 * @property lastDay 旅行の最後の日（[PlanStatusRules.tripLastDay]）。
 */
data class PlanCompletionCheck(
  val allVisited: Boolean,
  val lastDay: LocalDate?,
  val today: LocalDate,
) {
  /** 2 に当たる。 */
  val lastDayReached: Boolean get() = lastDay != null && !today.isBefore(lastDay)

  /** 条件のどれかに当たる。 */
  val met: Boolean get() = allVisited || lastDayReached

  /** [before] では当たっていなかった条件に、新しく当たった（保存のときに聞くか）。 */
  fun newlyMetSince(before: PlanCompletionCheck?): Boolean = if (before == null) met else (allVisited && !before.allVisited) || (lastDayReached && !before.lastDayReached)

  /** 帯に出す、当たっている条件（すべて訪れた → 最後の日が過ぎた → 今日が最後の日 の順に 1 つ）。当たらなければ null。 */
  val message: String? get() = when {
    allVisited -> "計画した場所にすべて行きました"
    lastDayReached && lastDay!!.isBefore(today) -> "最後の日が過ぎました"
    lastDayReached -> "今日が最後の日です"
    else -> null
  }
}

object PlanCompletion {

  /**
   * [detail] の計画の完了の条件。完了の候補（旅行中で、結び付いた経路をどれも記録していない）でなければ null。
   * [linked] は結び付いた経路、[starts] は経路の開始（記録中か）、[visits] は経路の立ち寄り。
   */
  fun check(
    detail: PlanDetail,
    linked: Set<Uuid>,
    starts: List<TrackStart>,
    visits: List<TrackVisit>,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
  ): PlanCompletionCheck? {
    if (detail.plan.status != PlanStatus.TRAVELING) return null
    if (PlanActuals.recordingTrackId(linked, starts) != null) return null
    val visited = PlanActuals.visitedPlaceIds(linked, visits)
    return PlanCompletionCheck(
      allVisited = detail.items.mapNotNull { it.place?.placeId }.all { it in visited },
      lastDay = PlanStatusRules.tripLastDay(detail.plan, starts.filter { it.trackId in linked }, zone),
      today = today,
    )
  }
}

/**
 * 「完了にしますか？」で見せる中身: 計画と、場所の行の数・行った数・行かなかった場所の名前（行の順・重なりなし）。
 */
data class PlanCompletePrompt(
  val planId: Uuid,
  val title: String,
  val placeCount: Int,
  val visitedCount: Int,
  val unvisitedNames: List<String>,
)
