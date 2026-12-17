package com.pathly.domain.query

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanVersionReason
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

// 計画の変更の履歴（→ docs/specs/plans.md の「変更の履歴」・adr/0054）。

/**
 * 計画の版。[detail] はその版の中身（行の場所はその時の名前と座標。行の id は版の中だけの通し番号）。
 * 読めない版（先の版の書き出しなど）は [detail] が null。[reason] は null＝保存。
 */
data class PlanVersion(
  val id: Uuid,
  val createdAt: Date,
  val reason: PlanVersionReason?,
  val detail: PlanDetail?,
)

/** 状態の変化。[versionId] は保存で状態も変わったときの、その保存でできた版。[reason] は知らない値なら null。 */
data class PlanStatusChange(
  val id: Uuid,
  val changedAt: Date,
  val status: PlanStatus,
  val reason: PlanStatusReason?,
  val versionId: Uuid?,
)

/** 計画の版と状態の変化（どちらも古い順）。 */
data class PlanHistoryLog(
  val versions: List<PlanVersion> = emptyList(),
  val statusChanges: List<PlanStatusChange> = emptyList(),
) {
  /** [versionId] の版の 1 つ前の版（最初の版・見つからなければ null）。 */
  fun previousOf(versionId: Uuid): PlanVersion? {
    val index = versions.indexOfFirst { it.id == versionId }
    return if (index > 0) versions[index - 1] else null
  }
}

/** 行が 1 つ前の版からどう変わったか。 */
enum class PlanRowChange {
  /** 前にもあって、同じ日にある。 */
  KEPT,

  /** この版で足した。 */
  ADDED,

  /** 前は別の日にあった。 */
  MOVED,
}

/**
 * 1 つ前の版との違いの、行の分。時刻・滞在の目安・メモは、変わったときだけ前の値を持つ（[timeChanged] などで見分ける。前が無しなら null）。
 */
data class PlanRowDiff(
  val change: PlanRowChange,
  /** [PlanRowChange.MOVED] のとき、前の日。 */
  val fromDay: Int? = null,
  val timeChanged: Boolean = false,
  val previousTime: Int? = null,
  val stayChanged: Boolean = false,
  val previousStay: Int? = null,
  val noteChanged: Boolean = false,
  val previousNote: String? = null,
)

/**
 * 版と 1 つ前の版との違い（→ docs/specs/plans.md の「版を見る」）。
 *
 * 行の対応は、場所の行は場所、予定の行は内容で取る（行の id は保存のたびに変わるため）。同じものが 2 つあれば並びの順に対応させる。
 */
data class PlanVersionDiff(
  val titleChanged: Boolean,
  val noteChanged: Boolean,
  val startDateChanged: Boolean,
  val previousStartDate: LocalDate?,
  val currentStartDate: LocalDate?,
  val previousDayCount: Int,
  /** 今の版の行の id → 違い。 */
  val rows: Map<Uuid, PlanRowDiff>,
  /** 前の版にあって、この版で無くなった行（前の版の行のまま。日も前の版の日）。 */
  val removed: List<PlanItemView>,
  /** 同じ日に残った行の並びが変わった日。 */
  val reorderedDays: Set<Int>,
  val dayCount: Int,
  /** 足した場所の行の数。 */
  val addedPlaces: Int,
  /** 足した予定の行の数。 */
  val addedMemos: Int,
) {
  val dayCountChanged: Boolean get() = previousDayCount != dayCount

  /** 同じ日に残った行の並びが変わった。 */
  val reordered: Boolean get() = reorderedDays.isNotEmpty()

  val removedPlaces: Int get() = removed.count { it.isPlace }
  val removedMemos: Int get() = removed.count { !it.isPlace }

  val movedCount: Int get() = rows.values.count { it.change == PlanRowChange.MOVED }
  val timeChangeCount: Int get() = rows.values.count { it.timeChanged }
  val stayChangeCount: Int get() = rows.values.count { it.stayChanged }
  val noteChangeCount: Int get() = rows.values.count { it.noteChanged }

  companion object {
    /** [current] の版を [previous] の版と比べる。 */
    fun of(previous: PlanDetail, current: PlanDetail): PlanVersionDiff {
      val prevItems = previous.normalized().items
      val curItems = current.normalized().items
      // 前の版の行を、対応の鍵ごとに並びの順で待たせる。
      val waiting = prevItems.withIndex().groupBy({ it.value.matchKey() }) { it }.mapValues { ArrayDeque(it.value) }.toMutableMap()
      val matchedPrev = mutableSetOf<Int>()
      val rows = LinkedHashMap<Uuid, PlanRowDiff>()
      // 同じ日に残った行の、前の版での並び（今の版の並びの順）。
      val keptOrder = mutableListOf<Pair<Int, Int>>()
      curItems.forEach { item ->
        val match = waiting[item.matchKey()]?.removeFirstOrNull()
        if (match == null) {
          rows[item.id] = PlanRowDiff(PlanRowChange.ADDED)
          return@forEach
        }
        matchedPrev += match.index
        val prev = match.value
        val moved = prev.dayIndex != item.dayIndex
        if (!moved) keptOrder += item.dayIndex to match.index
        rows[item.id] = PlanRowDiff(
          change = if (moved) PlanRowChange.MOVED else PlanRowChange.KEPT,
          fromDay = prev.dayIndex.takeIf { moved },
          timeChanged = prev.plannedTime != item.plannedTime,
          previousTime = prev.plannedTime,
          stayChanged = prev.stayMinutes != item.stayMinutes,
          previousStay = prev.stayMinutes,
          noteChanged = prev.note != item.note,
          previousNote = prev.note,
        )
      }
      val reorderedDays = keptOrder.groupBy({ it.first }) { it.second }.filterValues { indices -> indices.zipWithNext().any { (a, b) -> a > b } }.keys
      return PlanVersionDiff(
        titleChanged = previous.plan.title != current.plan.title,
        noteChanged = previous.plan.note != current.plan.note,
        startDateChanged = previous.plan.startDate != current.plan.startDate,
        previousStartDate = previous.plan.startDate,
        currentStartDate = current.plan.startDate,
        previousDayCount = previous.plan.dayCount,
        rows = rows,
        removed = prevItems.filterIndexed { index, _ -> index !in matchedPrev },
        reorderedDays = reorderedDays,
        dayCount = current.plan.dayCount,
        addedPlaces = curItems.count { it.isPlace && rows[it.id]?.change == PlanRowChange.ADDED },
        addedMemos = curItems.count { !it.isPlace && rows[it.id]?.change == PlanRowChange.ADDED },
      )
    }

    private fun PlanItemView.matchKey(): String = place?.let { "place:${it.placeId}" } ?: "memo:${title.orEmpty()}"
  }
}
