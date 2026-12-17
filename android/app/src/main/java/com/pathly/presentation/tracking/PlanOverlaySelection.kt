package com.pathly.presentation.tracking

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanActuals
import com.pathly.domain.query.PlanView
import java.time.LocalDate
import kotlin.uuid.Uuid

// 記録画面に重ねる計画の選び方（→ docs/specs/plans.md の「記録画面に重ねる」・adr/0051）。

/**
 * 記録画面に重ねる計画の、手で選んだ・外したもの。保存しない（アプリを使っている間だけ → ADR 0043 と同じ）。
 *
 * @property manualIds 手で重ねた計画（重ねた順）。
 * @property dismissedOn [dismissedIds] を外した日。日が変わると外したことを忘れる（次の日はまた自動で出る）。
 * @property dismissedIds 自動で重なる計画のうち、[dismissedOn] の日に外したもの。
 */
data class PlanOverlaySelection(
  val manualIds: List<Uuid> = emptyList(),
  val dismissedOn: LocalDate? = null,
  val dismissedIds: Set<Uuid> = emptySet(),
) {
  /** [today] に外している自動の計画。 */
  fun dismissed(today: LocalDate): Set<Uuid> = if (dismissedOn == today) dismissedIds else emptySet()

  /** 重ねる計画（自動で重なる計画を先に、続いて手で重ねた計画）。[existingIds] に無い計画（消した計画）は除く。 */
  fun shownIds(autoIds: List<Uuid>, existingIds: Set<Uuid>, today: LocalDate): List<Uuid> {
    val off = dismissed(today)
    return (autoIds.filter { it !in off } + manualIds).distinct().filter { it in existingIds }
  }

  /**
   * 重ねる・外す。自動で重なる計画は、外すとその日のうちは自動で戻さず、重ね直すと外したことを取り消す（手で重ねた計画にはしない。
   * 日付を変えて今日から外れたら、ほかの自動の計画と同じく消える）。ほかの計画は手で重ねた計画として足す・抜く。
   */
  fun toggle(planId: Uuid, on: Boolean, autoIds: List<Uuid>, today: LocalDate): PlanOverlaySelection {
    val isAuto = planId in autoIds
    val off = dismissed(today)
    return if (on) {
      if (isAuto) {
        copy(dismissedOn = today, dismissedIds = off - planId)
      } else {
        copy(manualIds = if (planId in manualIds) manualIds else manualIds + planId)
      }
    } else {
      copy(
        manualIds = manualIds - planId,
        dismissedOn = today,
        dismissedIds = if (isAuto) off + planId else off,
      )
    }
  }

  /** 消えた計画を手で重ねた計画から抜く（覚えておく意味が無いので）。 */
  fun prune(existingIds: Set<Uuid>): PlanOverlaySelection = if (manualIds.all { it in existingIds }) this else copy(manualIds = manualIds.filter { it in existingIds })
}

/**
 * 自動で重ねる計画: [today] が日付に入る計画（開始日の早い順）と、記録中の経路が結び付いた計画。どちらも完了・中止の計画は除く
 * （記録の開始で聞く候補と同じ）。
 */
fun autoOverlayPlanIds(datedPlans: List<PlanView>, recordingPlans: List<PlanView>, today: LocalDate): List<Uuid> {
  val todays = datedPlans.filter { PlanActuals.covers(it, today) }.sortedWith(compareBy({ it.startDate }, { it.id }))
  return (todays + recordingPlans).filter { it.status != PlanStatus.DONE && it.status != PlanStatus.CANCELLED }.map { it.id }.distinct()
}

/** 地図に出す日（[today] が日付に入れば今日の日、そうでなければ null ＝ 全部の日）。 */
fun overlayDayOf(plan: PlanView, today: LocalDate): Int? {
  val start = plan.startDate ?: return null
  if (!PlanActuals.covers(plan, today)) return null
  return (today.toEpochDay() - start.toEpochDay()).toInt() + 1
}
