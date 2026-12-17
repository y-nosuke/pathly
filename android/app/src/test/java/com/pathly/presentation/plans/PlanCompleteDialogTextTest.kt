package com.pathly.presentation.plans

import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test

/** 「完了にしますか？」の本文の行（→ docs/specs/plans.md の「完了にするか聞く」）。 */
class PlanCompleteDialogTextTest {

  private fun prompt(unvisited: List<String>, count: Int) = PlanCompletePrompt(uuid(1), "鎌倉散歩", count, count - unvisited.size, unvisited)

  @Test
  fun summaryLines_listUpToFiveNames() {
    assertEquals(listOf("計画した場所にすべて行きました（3/3）"), completeSummaryLines(prompt(emptyList(), 3)))
    assertEquals("場所の行が無ければ数は出さない", emptyList<String>(), completeSummaryLines(prompt(emptyList(), 0)))
    val names = (1..7).map { "場所$it" }
    assertEquals(
      listOf("行った 1/8", "行かなかった場所:", "・場所1", "・場所2", "・場所3", "・場所4", "・場所5", "ほか 2 件"),
      completeSummaryLines(prompt(names, 8)),
    )
  }
}
