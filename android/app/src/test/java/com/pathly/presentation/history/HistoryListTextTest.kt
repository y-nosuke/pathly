package com.pathly.presentation.history

import com.pathly.domain.query.TrackView
import com.pathly.testing.uuid
import com.pathly.util.DateFormatters
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

class HistoryListTextTest {

  private val start = Date(1_700_000_000_000L)

  private fun track(minutes: Long, meters: Double, name: String? = null, stopCount: Int = 0) = TrackView(
    id = uuid(minutes),
    startTime = start,
    endTime = Date(start.time + minutes * 60_000),
    isActive = false,
    name = name,
    stopCount = stopCount,
    storedDistanceMeters = meters,
    createdAt = start,
    updatedAt = start,
  )

  @Test
  fun statsBar_notFiltered_showsCountDistanceAndDuration() {
    val tracks = listOf(track(minutes = 90, meters = 1_250.0), track(minutes = 45, meters = 3_000.0))
    assertEquals(
      listOf("回数" to "2回", "距離" to "4.3 km", "時間" to "2時間15分"),
      historyStatsBarItems(tracks, totalCount = 2, isFiltered = false).map { it.label to it.value },
    )
  }

  // 絞り込み中は、絞った数字を全体と取り違えないよう全体の数を添える（一致していても絞り込み中であることは出す）。
  @Test
  fun statsBar_filtered_showsShownAndTotalCounts() {
    val tracks = listOf(track(minutes = 30, meters = 500.0))
    assertEquals("1 / 4回", historyStatsBarItems(tracks, totalCount = 4, isFiltered = true).first().value)
    assertEquals("1 / 1回", historyStatsBarItems(tracks, totalCount = 1, isFiltered = true).first().value)
  }

  // 名前があるときは日付を 2 行目に添え、名前が無いとき（日付が見出し）は省く。
  @Test
  fun rowSummaryParts_addsDateOnlyWhenNamed() {
    val time = "${DateFormatters.shortTime(start)}–${DateFormatters.shortTime(Date(start.time + 90 * 60_000))}"
    assertEquals(
      listOf("${DateFormatters.shortDate(start)} $time", "1.8 km", "立ち寄り3件"),
      trackRowSummaryParts(track(minutes = 90, meters = 1_800.0, name = "鎌倉", stopCount = 3)),
    )
    assertEquals(listOf(time, "1.8 km", "立ち寄り0件"), trackRowSummaryParts(track(minutes = 90, meters = 1_800.0)))
  }
}
