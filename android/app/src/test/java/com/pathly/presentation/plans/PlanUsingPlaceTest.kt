package com.pathly.presentation.plans

import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.PlanView
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.Date

/** 場所の編集の「この場所を入れた計画」の並びと行の文言（→ docs/specs/places.md の「一覧と詳細」）。 */
class PlanUsingPlaceTest {

  private val today = LocalDate.of(2026, 12, 25)

  private fun summary(id: Int, title: String, start: LocalDate?, dayCount: Int = 1, status: PlanStatus = PlanStatus.PLANNING, updatedAt: Long = 0) = PlanSummary(
    PlanView(uuid(id), title, null, start, dayCount, Date(0), Date(updatedAt), status = status),
    placeCount = 4,
  )

  @Test
  fun `計画の一覧の区分の順に並べ、区分の中も一覧と同じ順にする`() {
    val plans = listOf(
      summary(1, "終わった", today.minusDays(30), status = PlanStatus.DONE),
      summary(2, "日付なし・古い", null, updatedAt = 1),
      summary(3, "日付なし・新しい", null, updatedAt = 2),
      summary(4, "これから・遠い", today.plusDays(20)),
      summary(5, "これから・近い", today.plusDays(2)),
      summary(6, "日付が過ぎた", today.minusDays(3)),
      summary(7, "旅行中", today, status = PlanStatus.TRAVELING),
    ).mapIndexed { index, summary -> PlanUsingPlace(summary, listOf(index + 1)) }

    val ordered = plans.inPlanListOrder(today)

    assertEquals(
      listOf("旅行中", "日付が過ぎた", "これから・近い", "これから・遠い", "日付なし・新しい", "日付なし・古い", "終わった"),
      ordered.map { it.summary.plan.title },
    )
    assertEquals("何日目は計画と一緒に動く", listOf(7, 6, 5, 4, 3, 2, 1), ordered.map { it.days.single() })
  }

  @Test
  fun `一度も保存していない下書きが並んでも、それぞれ残る`() {
    val drafts = listOf(uuid(11), uuid(12)).map { draftId ->
      PlanUsingPlace(PlanSummary(PlanView(uuid(0), "新しい計画", null, null, 1, Date(0), Date(0)), 1, draftId), listOf(1))
    }

    assertEquals(setOf(uuid(11), uuid(12)), drafts.inPlanListOrder(today).map { it.summary.draftId }.toSet())
  }

  @Test
  fun `何日目かを日付の後ろに出し、日帰りと日付なしの1日では出さない`() {
    val trip = summary(1, "京都", LocalDate.now().withDayOfYear(10), dayCount = 3)
    assertEquals("${planDateSummary(trip.plan)} ・ 1日目・3日目 ・ 場所 4", planRowDetail(trip, listOf(1, 3)))

    val dayTrip = summary(2, "箱根", LocalDate.now().withDayOfYear(10))
    assertEquals("${planDateSummary(dayTrip.plan)} ・ 場所 4", planRowDetail(dayTrip, listOf(1)))

    // 区分の見出しが無いので「日付なし」も出す。計画の一覧では見出しがあるので日数だけ。
    assertEquals("日付なし ・ 日帰り ・ 場所 4", planRowDetail(summary(3, "いつか", null), listOf(1)))
    assertEquals("日付なし ・ 2日 ・ 2日目 ・ 場所 4", planRowDetail(summary(4, "いつか", null, dayCount = 2), listOf(2)))
    assertEquals("2日 ・ 場所 4", planRowDetail(summary(4, "いつか", null, dayCount = 2)))
  }
}
