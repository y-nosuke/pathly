package com.pathly.presentation.plans

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.newPlanDetail
import com.pathly.domain.query.withDates
import com.pathly.domain.query.withMemoAdded
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.math.abs
import kotlin.uuid.Uuid

/**
 * 計画のシートの行を取っ手で掴んで別の日へ移す（→ docs/specs/plans.md の「並べ替え」・#288）。
 * 並びの動かし方は PlanReorderTest。指への追従と端での送りはライブラリ（Reorderable）が受け持つ。
 */
@RunWith(AndroidJUnit4::class)
class PlanSheetReorderTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val reorders = mutableListOf<List<Pair<Uuid, Int>>>()
  private val removed = mutableListOf<Uuid>()

  private val actions = PlanSheetActions(
    onPickPlaces = {},
    onSearchPlace = {},
    onPickOnMap = {},
    onAddMemo = {},
    onSummaryClick = {},
    onDayClick = {},
    onRemoveDay = {},
    onItemClick = {},
    onEdit = {},
    onMoveToDay = {},
    onOpenPlace = {},
    onRemove = { removed += it.id },
    onReorder = { reorders += it },
  )

  /** 3 日 × 3 行（id は 日 * 10 + 番号）。 */
  private fun threeDays(): PlanDetail {
    var detail = newPlanDetail("並べ替え", Date(0)).withDates(null, 3)
    for (day in 1..3) for (i in 1..3) detail = detail.withMemoAdded(day, "${day}日目の$i", null, null, id = uuid(day * 10 + i))
    return detail
  }

  private fun setSheet(detail: PlanDetail) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.height(2000.dp)) {
          PlanSheetContent(detail = detail, listState = rememberLazyListState(), actions = actions)
        }
      }
    }
  }

  private fun handle(id: Uuid) = composeTestRule.onNodeWithTag("planItemHandle:$id", useUnmergedTree = true)

  private fun centerYInRoot(id: Uuid): Float = handle(id).getBoundsInRoot().let { (it.top + it.bottom).value / 2f }

  @Test
  fun dragUpAcrossTheHeader_staysUnderTheFinger_showsTheDay_andMovesToTheEndOfThePreviousDay() {
    setSheet(threeDays())
    val density = composeTestRule.density.density
    // まず少し（見出しを越えない分）動かして掴む。掴むまでの遊び（タッチスロップ）の分は行が付いてこないので、ここを基準にする。
    handle(uuid(21)).performTouchInput {
      down(center)
      repeat(3) { moveBy(Offset(0f, -5f * density)) }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("planItemMovingTo:1", useUnmergedTree = true).assertDoesNotExist()
    val grabbedY = centerYInRoot(uuid(21))

    // 1日目の「＋ 足す」を添えた 2日目の見出し（80dp ほど）を越える分だけ上へ。
    val moveDp = 100f
    handle(uuid(21)).performTouchInput {
      repeat(10) { moveBy(Offset(0f, -moveDp / 10f * density)) }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("planItemMovingTo:1", useUnmergedTree = true).assertIsDisplayed()
    // 入れ替えた後も、行は指と同じだけ動く（「＋ 足す」の行の分だけ飛ばない）。
    val drift = abs(centerYInRoot(uuid(21)) - (grabbedY - moveDp))
    assertTrue("指からのずれ ${drift}dp", drift < 4f)

    handle(uuid(21)).performTouchInput { up() }
    composeTestRule.waitForIdle()

    assertEquals(1, reorders.size)
    assertEquals(listOf(uuid(11) to 1, uuid(12) to 1, uuid(13) to 1, uuid(21) to 1, uuid(22) to 2, uuid(23) to 2, uuid(31) to 3, uuid(32) to 3, uuid(33) to 3), reorders.single())
  }

  @Test
  fun afterADrop_bothRowsCanStillBeSwipedAndGrabbed() {
    setSheet(threeDays())
    val density = composeTestRule.density.density
    // 12 を掴んで 13 と入れ替え、そのまま横にも揺らしてから離す（掴んでいる間は左払いが指を受け取らない）。
    handle(uuid(12)).performTouchInput {
      down(center)
      repeat(12) { moveBy(Offset(0f, 5f * density)) }
      repeat(4) { moveBy(Offset(-10f * density, 0f)) }
      up()
    }
    composeTestRule.waitForIdle()
    assertEquals(listOf(uuid(11) to 1, uuid(13) to 1, uuid(12) to 1, uuid(21) to 2, uuid(22) to 2, uuid(23) to 2, uuid(31) to 3, uuid(32) to 3, uuid(33) to 3), reorders.single())

    // 離した後も、押し出された行（13）を取っ手で掴める（#326）。上へ運んで 11 と入れ替える。
    handle(uuid(13)).performTouchInput {
      down(center)
      repeat(12) { moveBy(Offset(0f, -5f * density)) }
      up()
    }
    composeTestRule.waitForIdle()
    assertEquals(listOf(uuid(13) to 1, uuid(11) to 1, uuid(12) to 1, uuid(21) to 2, uuid(22) to 2, uuid(23) to 2, uuid(31) to 3, uuid(32) to 3, uuid(33) to 3), reorders.last())

    // 左払いもそのまま効く。
    composeTestRule.onNodeWithTag("planItem:${uuid(12)}", useUnmergedTree = true).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    assertEquals(listOf(uuid(12)), removed)
  }
}
