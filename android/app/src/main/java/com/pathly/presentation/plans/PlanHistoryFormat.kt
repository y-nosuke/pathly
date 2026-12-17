package com.pathly.presentation.plans

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanVersionReason
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanRowChange
import com.pathly.domain.query.PlanRowDiff
import com.pathly.domain.query.PlanStatusChange
import com.pathly.domain.query.PlanVersion
import com.pathly.domain.query.PlanVersionDiff
import com.pathly.presentation.common.LIST_SEPARATOR
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlin.uuid.Uuid

// 変更の履歴の画面の文言と並べ方（→ docs/specs/plans.md の「変更の履歴」）。

/** 履歴の一覧の 1 行（新しい順に並べる）。 */
internal sealed interface PlanHistoryEntry {
  val key: String
  val at: Date
  val title: String

  /**
   * 版の行。[changes] は 1 つ前の版から変わったもの（前 → 後）。[summary] は変わったものが無いとき（「中身の変更なし」）と、
   * 最初の版（中身の要約）に出す。読めない版は [readable] が false で押せない。
   */
  data class Version(
    val versionId: Uuid,
    override val at: Date,
    override val title: String,
    val summary: String?,
    val readable: Boolean,
    val changes: List<HistoryChangeLine> = emptyList(),
  ) : PlanHistoryEntry {
    override val key: String get() = "version:$versionId"
  }

  /** 状態の変化の行（押しても何も開かない）。 */
  data class Status(val changeId: Uuid, override val at: Date, override val title: String) : PlanHistoryEntry {
    override val key: String get() = "status:$changeId"
  }
}

/**
 * 履歴の一覧の行（新しい順）。保存で状態も変わったもの（状態の変化に版がひも付いている）は、版の行 1 つにまとめる。
 */
internal fun planHistoryEntries(log: PlanHistoryLog, today: LocalDate = LocalDate.now()): List<PlanHistoryEntry> {
  val versionIds = log.versions.map { it.id }.toSet()
  val attached = log.statusChanges.filter { it.versionId in versionIds }.groupBy { it.versionId }
  val previousStatus = previousStatuses(log.statusChanges)
  val versions = log.versions.mapIndexed { index, version ->
    val previous = log.versions.getOrNull(index - 1)
    val diff = diffOf(previous, version)
    val base = versionTitle(version, diff, isFirst = index == 0, isLatest = index == log.versions.lastIndex)
    val statuses = attached[version.id].orEmpty().map { statusResult(it.status) }
    val changes = if (diff != null && previous?.detail != null && version.detail != null) diffLines(previous.detail, version.detail, diff, today) else emptyList()
    PlanHistoryEntry.Version(
      versionId = version.id,
      at = version.createdAt,
      title = (listOf(base) + statuses).joinToString(LIST_SEPARATOR),
      summary = when {
        version.detail == null -> null
        diff != null -> "中身の変更なし".takeIf { changes.isEmpty() }
        index == 0 || previous?.detail == null -> contentSummary(version.detail, today)
        else -> null
      },
      readable = version.detail != null,
      changes = changes,
    )
  }
  val statuses = log.statusChanges.filter { it.versionId !in versionIds }.map {
    PlanHistoryEntry.Status(it.id, it.changedAt, statusTitle(it, previousStatus[it.id]))
  }
  // 同じ時刻なら、版（保存）より状態の変化を新しい側に置く（保存してから状態が変わる）。
  return (versions + statuses).sortedWith(compareByDescending<PlanHistoryEntry> { it.at }.thenBy { if (it is PlanHistoryEntry.Status) 0 else 1 })
}

/** [version] と 1 つ前の版との違い（最初の版・どちらかが読めなければ null）。 */
internal fun diffOf(previous: PlanVersion?, version: PlanVersion): PlanVersionDiff? {
  val before = previous?.detail ?: return null
  val after = version.detail ?: return null
  return PlanVersionDiff.of(before, after)
}

/** 状態の変化ごとの、その前の状態（最初の変化は準備中から）。 */
private fun previousStatuses(changes: List<PlanStatusChange>): Map<Uuid, PlanStatus> {
  var current = PlanStatus.PLANNING
  return changes.sortedWith(compareBy({ it.changedAt }, { it.id })).associate { change -> (change.id to current).also { current = change.status } }
}

private fun versionTitle(version: PlanVersion, diff: PlanVersionDiff?, isFirst: Boolean, isLatest: Boolean): String {
  val removedName = diff?.removed?.firstOrNull { it.isPlace }?.place?.name?.takeIf { it.isNotBlank() }
  return when (version.reason) {
    PlanVersionReason.PLACE_DELETED -> removedName?.let { "場所『$it』を消したため外れた" } ?: "場所を消したため外れた"

    PlanVersionReason.PLACE_MERGED -> removedName?.let { "場所『$it』をまとめたため付け替わった" } ?: "場所をまとめたため付け替わった"

    null -> when {
      isFirst && isLatest -> "最初の計画（今の版）"
      isFirst -> "最初の計画"
      isLatest -> "今の版"
      else -> "保存"
    }
  }
}

/** 状態の変化の行の文言（何になったかと理由）。 */
internal fun statusTitle(change: PlanStatusChange, previous: PlanStatus?): String = when (change.reason) {
  PlanStatusReason.MANUAL -> "${change.status.label}にした"

  PlanStatusReason.UNDO -> when (previous) {
    PlanStatus.DONE, PlanStatus.CANCELLED -> "${previous.label}を取り消した"
    else -> "取り消した"
  } + "（${change.status.label}）"

  PlanStatusReason.LINKED -> "経路を結び付けて" + statusResult(change.status)

  PlanStatusReason.UNLINKED -> "経路が外れて" + statusResult(change.status)

  PlanStatusReason.TRACK_DELETED -> "経路を消して" + statusResult(change.status)

  PlanStatusReason.RECORDING_STOPPED -> "記録を止めて" + statusResult(change.status)

  PlanStatusReason.RECORDING_RESUMED -> "記録を再開して" + statusResult(change.status)

  PlanStatusReason.DATES_CHANGED -> "日付を変えて" + statusResult(change.status)

  PlanStatusReason.DAY_PASSED -> "最後の日が過ぎて" + statusResult(change.status)

  null -> statusResult(change.status)
}

/** 「旅行中になった」「準備中に戻った」「完了」「中止」。 */
private fun statusResult(status: PlanStatus): String = when (status) {
  PlanStatus.PLANNING -> "準備中に戻った"
  PlanStatus.TRAVELING -> "旅行中になった"
  PlanStatus.DONE, PlanStatus.CANCELLED -> status.label
}

/**
 * 1 つ前の版との違いの要約（「日数 2→3・場所 +1 −1・時刻 2」）。変わったものだけを並べる。
 * 中身の違いが無ければ（場所の名前だけ変わった版など）「中身の変更なし」。
 */
internal fun diffSummary(diff: PlanVersionDiff, today: LocalDate = LocalDate.now()): String {
  fun counts(label: String, added: Int, removed: Int): String? {
    if (added == 0 && removed == 0) return null
    return label + " " + listOfNotNull("+$added".takeIf { added > 0 }, "−$removed".takeIf { removed > 0 }).joinToString(" ")
  }
  val parts = listOfNotNull(
    "名前".takeIf { diff.titleChanged },
    "計画のメモ".takeIf { diff.noteChanged },
    "日付 ${shortDate(diff.previousStartDate, today)}→${shortDate(diff.currentStartDate, today)}".takeIf { diff.startDateChanged },
    "日数 ${diff.previousDayCount}→${diff.dayCount}".takeIf { diff.dayCountChanged },
    counts("場所", diff.addedPlaces, diff.removedPlaces),
    counts("予定", diff.addedMemos, diff.removedMemos),
    "別の日へ ${diff.movedCount}".takeIf { diff.movedCount > 0 },
    "時刻 ${diff.timeChangeCount}".takeIf { diff.timeChangeCount > 0 },
    "滞在 ${diff.stayChangeCount}".takeIf { diff.stayChangeCount > 0 },
    "行のメモ ${diff.noteChangeCount}".takeIf { diff.noteChangeCount > 0 },
    "並び".takeIf { diff.reordered },
  )
  return parts.joinToString(LIST_SEPARATOR).ifEmpty { "中身の変更なし" }
}

/** 履歴の一覧の、変わったものの種類（色を分ける）。 */
internal enum class HistoryChangeKind { ADDED, REMOVED, CHANGED }

/** 履歴の一覧の、変わったもの 1 つ（「名前 鎌倉 → 鎌倉と江ノ島」「＋ 江ノ島（2日目）」）。 */
internal data class HistoryChangeLine(val kind: HistoryChangeKind, val text: String)

/**
 * 1 つ前の版から変わったものを、1 つずつ「前 → 後」で並べる（→ docs/specs/plans.md の「履歴の一覧」）。
 * 並びは 名前・日付・日数・計画のメモ・足した行・外した行・移した行・時刻・滞在・行のメモ・並べ替えた日。
 */
internal fun diffLines(previous: PlanDetail, current: PlanDetail, diff: PlanVersionDiff, today: LocalDate = LocalDate.now()): List<HistoryChangeLine> = buildList {
  fun changed(label: String, text: String) = add(HistoryChangeLine(HistoryChangeKind.CHANGED, "$label $text"))
  val before = previous.plan
  val after = current.plan
  if (diff.titleChanged) changed("名前", "${clip(before.title)} → ${clip(after.title)}")
  if (diff.startDateChanged) changed("日付", "${shortDate(diff.previousStartDate, today)} → ${shortDate(diff.currentStartDate, today)}")
  if (diff.dayCountChanged) changed("日数", "${dayCountLabel(diff.previousDayCount)} → ${dayCountLabel(diff.dayCount)}")
  if (diff.noteChanged) changed("計画のメモ", "${clipOrNone(before.note)} → ${clipOrNone(after.note)}")
  val rows = current.items.mapNotNull { item -> diff.rows[item.id]?.let { item to it } }
  rows.filter { it.second.change == PlanRowChange.ADDED }.forEach { (item, _) ->
    add(HistoryChangeLine(HistoryChangeKind.ADDED, "＋ ${clip(item.label)}${dayNote(item.dayIndex, after.isDayTrip)}"))
  }
  diff.removed.forEach { item ->
    add(HistoryChangeLine(HistoryChangeKind.REMOVED, "− ${clip(item.label)}${dayNote(item.dayIndex, before.isDayTrip)}"))
  }
  rows.filter { it.second.change == PlanRowChange.MOVED }.forEach { (item, row) ->
    changed("移動", "${clip(item.label)} ${row.fromDay}日目 → ${item.dayIndex}日目")
  }
  rows.filter { it.second.timeChanged }.forEach { (item, row) ->
    changed("時刻", "${clip(item.label)} ${row.previousTime?.let { formatClock(it) } ?: "なし"} → ${item.plannedTime?.let { formatClock(it) } ?: "なし"}")
  }
  rows.filter { it.second.stayChanged && it.first.isPlace }.forEach { (item, row) ->
    changed("滞在", "${clip(item.label)} ${row.previousStay?.let { stayLabel(it) } ?: "なし"} → ${item.stayMinutes?.let { stayLabel(it) } ?: "なし"}")
  }
  rows.filter { it.second.noteChanged }.forEach { (item, row) ->
    changed("メモ", "${clip(item.label)} ${clipOrNone(row.previousNote)} → ${clipOrNone(item.note)}")
  }
  diff.reorderedDays.sorted().forEach { day -> changed("並び", if (after.isDayTrip) "並べ替えた" else "${day}日目を並べ替えた") }
}

/** 行の日（「（2日目）」。日帰りなら付けない）。 */
private fun dayNote(day: Int, dayTrip: Boolean): String = if (dayTrip) "" else "（${day}日目）"

/** 長い名前・メモは 1 行に収まるよう切る（改行は空白に）。 */
private fun clip(text: String, max: Int = CHANGE_TEXT_MAX): String {
  val flat = text.replace(Regex("\\s+"), " ").trim()
  return if (flat.length > max) flat.take(max) + "…" else flat
}

private fun clipOrNone(text: String?): String = text?.takeIf { it.isNotBlank() }?.let { clip(it) } ?: "なし"

private const val CHANGE_TEXT_MAX = 12

/** 最初の版の中身の要約（「11/20(木) 日帰り・場所 5・予定 1」）。 */
internal fun contentSummary(detail: PlanDetail, today: LocalDate = LocalDate.now()): String {
  val places = detail.items.count { it.isPlace }
  val memos = detail.items.size - places
  return listOfNotNull(planDateSummary(detail.plan, today), "場所 ${places}件", "予定 ${memos}件".takeIf { memos > 0 }).joinToString(LIST_SEPARATOR)
}

private fun shortDate(date: LocalDate?, today: LocalDate): String = date?.let { if (it.year == today.year) "${it.monthValue}/${it.dayOfMonth}" else "${it.year}/${it.monthValue}/${it.dayOfMonth}" } ?: "日付なし"

private val HISTORY_TIME = DateTimeFormatter.ofPattern("M/d H:mm")
private val HISTORY_TIME_WITH_YEAR = DateTimeFormatter.ofPattern("yyyy/M/d H:mm")

/** 履歴の時刻（「12/2 9:10」。今年でなければ年を添える）。 */
internal fun historyTime(date: Date, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now()): String {
  val time = date.toInstant().atZone(zone)
  return (if (time.year == today.year) HISTORY_TIME else HISTORY_TIME_WITH_YEAR).format(time)
}

/** 版を見る画面のシートの 1 行。 */
internal sealed interface VersionSheetEntry {
  val key: String

  data class Header(val day: Int) : VersionSheetEntry {
    override val key: String get() = "day:$day"
  }

  /** この版の行と、1 つ前の版との違い（最初の版は null）。 */
  data class Row(val item: PlanItemView, val diff: PlanRowDiff?) : VersionSheetEntry {
    override val key: String get() = "row:${item.id}"
  }

  /** 1 つ前の版にあって、この版で外した行（灰色で出す）。 */
  data class Removed(val item: PlanItemView, val index: Int) : VersionSheetEntry {
    override val key: String get() = "removed:$index"
  }
}

/**
 * 版を見る画面のシートの並び: 日の見出し（日帰りは無し）・この版の行・外した行。
 * 外した行は、前の版でその行のすぐ前にあった（この版にも同じ日に残った）行の後ろに置く。無ければその日の頭。
 * 前の版の日がこの版に無ければ、最後の日の末尾に置く。
 */
internal fun versionSheetEntries(detail: PlanDetail, previous: PlanDetail?, diff: PlanVersionDiff?): List<VersionSheetEntry> {
  val plan = detail.plan
  val items = detail.items
  // 外した行を、置く所（この版の行の id の後ろ、または日の頭）ごとに分ける。
  val afterRow = mutableMapOf<Uuid, MutableList<VersionSheetEntry.Removed>>()
  val dayStart = mutableMapOf<Int, MutableList<VersionSheetEntry.Removed>>()
  val dayEnd = mutableMapOf<Int, MutableList<VersionSheetEntry.Removed>>()
  if (diff != null && previous != null) {
    val prevItems = previous.items
    // 前の版の行 → この版で対応する行（同じ日に残ったものだけ）。外した行の置き場所を探すのに使う。
    val keptMatch = matchKept(prevItems, items, diff)
    diff.removed.forEachIndexed { index, removed ->
      val entry = VersionSheetEntry.Removed(removed, index)
      if (removed.dayIndex > plan.dayCount) {
        dayEnd.getOrPut(plan.dayCount) { mutableListOf() } += entry
        return@forEachIndexed
      }
      val before = prevItems.takeWhile { it != removed }.filter { it.dayIndex == removed.dayIndex }.asReversed().firstNotNullOfOrNull { keptMatch[it] }
      if (before != null) afterRow.getOrPut(before) { mutableListOf() } += entry else dayStart.getOrPut(removed.dayIndex) { mutableListOf() } += entry
    }
  }
  return buildList {
    for (day in 1..plan.dayCount) {
      if (!plan.isDayTrip) add(VersionSheetEntry.Header(day))
      addAll(dayStart[day].orEmpty())
      items.filter { it.dayIndex == day }.forEach { item ->
        add(VersionSheetEntry.Row(item, diff?.rows?.get(item.id)))
        addAll(afterRow[item.id].orEmpty())
      }
      addAll(dayEnd[day].orEmpty())
    }
  }
}

/** 前の版の行 → この版で同じ日に残った対応する行の id（[PlanVersionDiff.of] と同じ対応の取り方）。 */
private fun matchKept(prevItems: List<PlanItemView>, items: List<PlanItemView>, diff: PlanVersionDiff): Map<PlanItemView, Uuid> {
  val removed = diff.removed.toSet()
  val waiting = prevItems.filter { it !in removed }.groupBy { it.historyKey() }.mapValues { ArrayDeque(it.value) }
  val result = HashMap<PlanItemView, Uuid>()
  items.forEach { item ->
    if (diff.rows[item.id]?.change == PlanRowChange.ADDED) return@forEach
    val prev = waiting[item.historyKey()]?.removeFirstOrNull() ?: return@forEach
    if (prev.dayIndex == item.dayIndex) result[prev] = item.id
  }
  return result
}

private fun PlanItemView.historyKey(): String = place?.let { "place:${it.placeId}" } ?: "memo:${title.orEmpty()}"
