package com.pathly.presentation.plans

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanVersionReason
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanRowChange
import com.pathly.domain.query.PlanRowDiff
import com.pathly.domain.query.PlanStatusChange
import com.pathly.domain.query.PlanVersion
import com.pathly.domain.query.PlanVersionDiff
import com.pathly.domain.query.PlanView
import com.pathly.testing.n
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/** 変更の履歴の文言と並べ方（→ docs/specs/plans.md の「変更の履歴」）。 */
class PlanHistoryFormatTest {

  private val today = LocalDate.of(2026, 11, 30)

  private fun place(id: Uuid, day: Int, placeId: Uuid, name: String = "場所${placeId.n}", time: Int? = null) = PlanItemView(id, uuid(1), day, 0, PlanPlace(placeId, name, 35.0, 139.0), null, null, time, null)

  private fun detail(vararg items: PlanItemView, days: Int = 1) = PlanDetail(PlanView(uuid(1), "鎌倉", null, null, days, Date(0), Date(0)), items.mapIndexed { i, it -> it.copy(position = i) })

  private fun at(minutes: Long) = Date(1_764_000_000_000L + minutes * 60_000)

  @Test
  fun `新しい順に並べ、保存で変わった状態は版の行にまとめる`() {
    val log = PlanHistoryLog(
      versions = listOf(
        PlanVersion(uuid(1), at(0), null, detail(place(uuid(1), 1, uuid(10)), place(uuid(2), 1, uuid(20)))),
        PlanVersion(uuid(2), at(10), PlanVersionReason.PLACE_DELETED, detail(place(uuid(1), 1, uuid(10)))),
        PlanVersion(uuid(3), at(30), null, detail(place(uuid(1), 1, uuid(10)), days = 2)),
      ),
      statusChanges = listOf(
        PlanStatusChange(uuid(1), at(20), PlanStatus.TRAVELING, PlanStatusReason.LINKED, null),
        PlanStatusChange(uuid(2), at(30), PlanStatus.PLANNING, PlanStatusReason.DATES_CHANGED, versionId = uuid(3)),
      ),
    )

    val entries = planHistoryEntries(log, today)

    assertEquals(
      listOf("今の版 ・ 準備中に戻った", "経路を結び付けて旅行中になった", "場所『場所20』を消したため外れた", "最初の計画"),
      entries.map { it.title },
    )
    assertEquals(listOf("日数 日帰り → 2日"), (entries[0] as PlanHistoryEntry.Version).changes.map { it.text })
    assertEquals(null, (entries[0] as PlanHistoryEntry.Version).summary)
    assertEquals(listOf("− 場所20"), (entries[2] as PlanHistoryEntry.Version).changes.map { it.text })
    assertEquals("日付なし ・ 日帰り ・ 場所 2件", (entries[3] as PlanHistoryEntry.Version).summary)
  }

  @Test
  fun `読めない版は押せない`() {
    val log = PlanHistoryLog(versions = listOf(PlanVersion(uuid(1), at(0), null, null)))

    val entry = planHistoryEntries(log, today).single() as PlanHistoryEntry.Version

    assertFalse(entry.readable)
  }

  @Test
  fun `取り消しは前の状態を言う`() {
    val changes = listOf(
      PlanStatusChange(uuid(1), at(0), PlanStatus.CANCELLED, PlanStatusReason.MANUAL, null),
      PlanStatusChange(uuid(2), at(5), PlanStatus.PLANNING, PlanStatusReason.UNDO, null),
    )

    val titles = planHistoryEntries(PlanHistoryLog(statusChanges = changes), today).map { it.title }

    assertEquals(listOf("中止を取り消した（準備中）", "中止にした"), titles)
  }

  @Test
  fun `違いの要約は変わったものだけ並べる`() {
    val before = detail(place(uuid(1), 1, uuid(10), time = 600), place(uuid(2), 1, uuid(20)))
    val after = detail(place(uuid(3), 1, uuid(10), time = 570), place(uuid(4), 1, uuid(30)), days = 3)

    assertEquals("日数 1→3 ・ 場所 +1 −1 ・ 時刻 1", diffSummary(PlanVersionDiff.of(before, after), today))
  }

  @Test
  fun `変わったものを 1 つずつ前と後で並べ、種類で色を分ける`() {
    val before = PlanDetail(
      PlanView(uuid(1), "鎌倉", null, null, 2, Date(0), Date(0)),
      listOf(place(uuid(1), 1, uuid(10), "鶴岡八幡宮", time = 600), place(uuid(2), 1, uuid(20), "長谷寺"), place(uuid(3), 2, uuid(30), "江ノ島"), place(uuid(4), 2, uuid(50), "大仏"), place(uuid(5), 2, uuid(60), "銭洗弁天")),
    ).let { d -> d.copy(items = d.items.mapIndexed { i, it -> it.copy(position = i) }) }
    val after = PlanDetail(
      PlanView(uuid(1), "鎌倉と江ノ島をめぐる長い名前の旅行", null, LocalDate.of(2026, 12, 1), 3, Date(0), Date(0)),
      listOf(place(uuid(11), 1, uuid(10), "鶴岡八幡宮", time = 570), place(uuid(12), 1, uuid(30), "江ノ島"), place(uuid(13), 2, uuid(40), "小町通り"), place(uuid(14), 2, uuid(60), "銭洗弁天"), place(uuid(15), 2, uuid(50), "大仏")),
    ).let { d -> d.copy(items = d.items.mapIndexed { i, it -> it.copy(position = i) }) }

    val lines = diffLines(before, after, PlanVersionDiff.of(before, after), today)

    assertEquals(
      listOf(
        "名前 鎌倉 → 鎌倉と江ノ島をめぐる長い…",
        "日付 日付なし → 12/1",
        "日数 2日 → 3日",
        "＋ 小町通り（2日目）",
        "− 長谷寺（1日目）",
        "移動 江ノ島 2日目 → 1日目",
        "時刻 鶴岡八幡宮 10:00 → 9:30",
        "並び 2日目を並べ替えた",
      ),
      lines.map { it.text },
    )
    assertEquals(
      listOf(HistoryChangeKind.CHANGED, HistoryChangeKind.CHANGED, HistoryChangeKind.CHANGED, HistoryChangeKind.ADDED, HistoryChangeKind.REMOVED, HistoryChangeKind.CHANGED, HistoryChangeKind.CHANGED, HistoryChangeKind.CHANGED),
      lines.map { it.kind },
    )
  }

  @Test
  fun `中身が同じ版は「中身の変更なし」`() {
    val log = PlanHistoryLog(versions = listOf(PlanVersion(uuid(1), at(0), null, detail(place(uuid(1), 1, uuid(10)))), PlanVersion(uuid(2), at(5), null, detail(place(uuid(2), 1, uuid(10), name = "新しい名前")))))

    val entry = planHistoryEntries(log, today).first() as PlanHistoryEntry.Version

    assertEquals("中身の変更なし", entry.summary)
    assertEquals(emptyList<HistoryChangeLine>(), entry.changes)
  }

  @Test
  fun `外した行は、前の版でそのすぐ前にあった行の後ろに置く`() {
    val previous = detail(place(uuid(1), 1, uuid(10)), place(uuid(2), 1, uuid(20)), place(uuid(3), 1, uuid(30)))
    val current = detail(place(uuid(11), 1, uuid(10)), place(uuid(13), 1, uuid(30)))
    val diff = PlanVersionDiff.of(previous, current)

    val entries = versionSheetEntries(current, previous, diff)

    assertEquals(
      listOf("row:場所10", "removed:場所20", "row:場所30"),
      entries.map {
        when (it) {
          is VersionSheetEntry.Row -> "row:${it.item.label}"
          is VersionSheetEntry.Removed -> "removed:${it.item.label}"
          is VersionSheetEntry.Header -> "day:${it.day}"
        }
      },
    )
  }

  @Test
  fun `前の時刻を添える`() {
    val item = place(uuid(1), 1, uuid(10), time = 570)

    assertEquals("10:00 着", previousTimeNote(item, PlanRowDiff(PlanRowChange.KEPT, timeChanged = true, previousTime = 600)))
    assertEquals("着く時刻なし", previousTimeNote(item, PlanRowDiff(PlanRowChange.KEPT, timeChanged = true, previousTime = null)))
    assertEquals(null, previousTimeNote(item, PlanRowDiff(PlanRowChange.KEPT)))
  }
}
