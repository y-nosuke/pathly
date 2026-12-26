package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.presentation.plans.inPlanListOrder
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の編集の「この場所を入れた計画」（→ docs/specs/places.md の「一覧と詳細」）。一覧の中身と並び、押すと計画の詳細へ移って、
 * 戻ると元のシートが編集の途中のまま出ることを確かめる（使っている計画を求める DB は PlanRepositoryIntegrationTest）。
 */
@RunWith(AndroidJUnit4::class)
class PlaceInPlansTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val today = LocalDate.now()
  private val placeId = uuid(1)
  private val plans = MutableStateFlow<List<PlanUsingPlace>>(emptyList())
  private val openedPlans = mutableListOf<Pair<Uuid, Uuid?>>()
  private lateinit var navController: NavHostController

  private fun plan(id: Int, title: String, start: LocalDate?, dayCount: Int = 1, status: PlanStatus = PlanStatus.PLANNING) = PlanSummary(PlanView(uuid(id), title, null, start, dayCount, Date(0), Date(0), status = status), placeCount = 4)

  private val item = PlaceListItem(
    place = PlaceView(placeId, "喫茶ひなた", 35.32, 139.55, null, null, null, null, null, Date(0), Date(0)),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )

  private val observed = MutableStateFlow<PlaceListItem?>(item)

  private val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
    override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = observed
    override fun plansFor(placeId: Uuid): Flow<List<PlanUsingPlace>> = plans.map { it.inPlanListOrder(today) }
    override suspend fun registeredPlaceFor(facility: PickedFacility) = SameFacilityPlace(placeId, "喫茶ひなた")
  }

  /** 場所のシートを出す画面と、計画の詳細の代わりの画面。 */
  private fun setSheet(first: PlaceSheetTarget = PlaceSheetTarget.Existing(placeId)) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        navController = rememberNavController()
        NavHost(navController, startDestination = "map") {
          composable("map") {
            var target by rememberPlaceSheetTarget()
            Box(modifier = Modifier.fillMaxSize()) {
              Text("開く", modifier = Modifier.clickable { target = first })
              PlaceEditHost(
                placeEdit = placeEdit,
                target = target,
                onDismiss = { target = null },
                onOpenTrack = {},
                onAddStop = null,
                mainPlaceId = null,
                registerOptions = null,
                snackbarHostState = null,
                onRestoreTarget = { target = it },
                onOpenPlan = { planId, draftId ->
                  openedPlans += planId to draftId
                  navController.navigate("plan")
                },
              )
            }
          }
          composable("plan") { Text("計画の詳細") }
        }
      }
    }
    composeTestRule.onNodeWithText("開く").performClick()
    composeTestRule.waitForIdle()
  }

  @Test
  fun `計画の一覧と同じ順に並び、何日目かと印を添える`() {
    plans.value = listOf(
      PlanUsingPlace(plan(12, "やめた旅行", today.minusDays(20), status = PlanStatus.CANCELLED), listOf(1)),
      PlanUsingPlace(plan(11, "京都旅行", today.plusDays(10), dayCount = 3).copy(draftId = uuid(21)), listOf(1, 3)),
      PlanUsingPlace(plan(10, "今日の散歩", today, status = PlanStatus.TRAVELING).copy(isRecording = true), listOf(1)),
    )
    setSheet()

    composeTestRule.onNodeWithText("この場所を入れた計画（3件）").performScrollTo().assertIsDisplayed()
    val tops = listOf(10, 11, 12).map { id ->
      composeTestRule.onNodeWithTag("planRow:plan:${uuid(id)}").fetchSemanticsNode().positionInRoot.y
    }
    assertEquals("旅行中 → これから → 終わった", tops.sorted(), tops)
    composeTestRule.onNodeWithText("1日目・3日目", substring = true).assertExists()
    assertEquals("日帰りの計画に何日目は出さない", 1, composeTestRule.onAllNodesWithText("日目", substring = true).fetchSemanticsNodes().size)
    listOf("planCancelledMark", "planDraftMark").forEach { tag ->
      assertEquals(tag, 1, composeTestRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)
    }
    composeTestRule.onNodeWithText("記録中", substring = true).assertExists()

    // 削除の下の件数は、一覧の件数と同じ。
    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithText("3 件の計画から外れます", useUnmergedTree = true).assertIsDisplayed()
  }

  @Test
  fun `どの計画にも入れていなければ節も削除の一言も出さず、外れたら消える`() {
    plans.value = listOf(PlanUsingPlace(plan(10, "京都旅行", null), listOf(1)))
    setSheet()
    composeTestRule.onNodeWithText("この場所を入れた計画（1件）").assertExists()

    plans.value = emptyList()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("この場所を入れた計画", substring = true).assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithText("件の計画から外れます", substring = true, useUnmergedTree = true).assertDoesNotExist()
  }

  @Test
  fun `行を押すと計画の詳細へ移り、戻ると元のシートが編集の途中のまま出る`() {
    plans.value = listOf(PlanUsingPlace(plan(10, "京都旅行", null).copy(draftId = uuid(21)), listOf(1)))
    setSheet()
    editAndOpenPlanThenReturn()

    assertEquals(listOf(uuid(10) to uuid(21)), openedPlans)
  }

  @Test
  fun `検索で選んだ登録済みの施設から開いたシートも、戻ると編集の途中のまま出る`() {
    plans.value = listOf(PlanUsingPlace(plan(10, "京都旅行", null), listOf(1)))
    setSheet(PlaceSheetTarget.NewSearchResult(PlaceSearchResult("gp-1", "喫茶ひなた", null, null, 35.32, 139.55)))
    editAndOpenPlanThenReturn()
  }

  @Test
  fun `上に開いた画面で場所を消して戻ると、シートは閉じている`() {
    plans.value = listOf(PlanUsingPlace(plan(10, "京都旅行", null), listOf(1)))
    setSheet()
    composeTestRule.onNodeWithText("京都旅行").performScrollTo().performClick()
    composeTestRule.onNodeWithText("計画の詳細").assertIsDisplayed()

    observed.value = null
    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("開く").assertIsDisplayed()
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
    composeTestRule.onNodeWithText("▲ 入力に戻る").assertDoesNotExist()
  }

  private fun editAndOpenPlanThenReturn() {
    composeTestRule.onNodeWithTag("placeSave").assertIsNotEnabled()
    composeTestRule.onNodeWithText("行きたい").performScrollTo().performClick()
    composeTestRule.onNodeWithText("優先度").assertExists()

    composeTestRule.onNodeWithText("京都旅行").performScrollTo().performClick()
    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
    composeTestRule.onNodeWithText("計画の詳細").assertIsDisplayed()

    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
    composeTestRule.onNodeWithText("喫茶ひなた").assertExists()
    composeTestRule.onNodeWithText("優先度").assertExists()
  }
}
