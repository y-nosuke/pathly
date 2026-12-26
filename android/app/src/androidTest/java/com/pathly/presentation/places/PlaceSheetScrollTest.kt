package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の編集のシートのスクロールの位置（→ docs/specs/places.md の「一覧と詳細」）。計画・お出掛けの行から別の画面を開いて戻っても
 * 離れる前の位置のままで、別の場所のシートは先頭から始まることを確かめる。DB から一覧が後から届くのを、門を開けて真似る。
 */
@RunWith(AndroidJUnit4::class)
class PlaceSheetScrollTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val visitsReady = MutableStateFlow(true)
  private val plansReady = MutableStateFlow(true)
  private lateinit var navController: NavHostController

  private val visits = List(12) {
    PlaceVisit(stopId = uuid(100 + it), trackId = uuid(200 + it), outingDate = Date(0), arrivalTime = Date(0), departureTime = Date(60_000), note = "訪問メモ$it")
  }
  private val plans = List(6) {
    PlanUsingPlace(PlanSummary(PlanView(uuid(10 + it), "計画$it", null, null, 1, Date(0), Date(0)), placeCount = 1), listOf(1))
  }

  private val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
    override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = flowOf(item(placeId))
    override fun visitsFor(placeId: Uuid): Flow<List<PlaceVisit>> = visitsReady.filter { it }.map { visits }
    override fun plansFor(placeId: Uuid): Flow<List<PlanUsingPlace>> = plansReady.filter { it }.map { plans }
  }

  @Test
  fun `計画の行から計画の詳細を開いて戻ると、シートの中は離れる前の位置のまま`() {
    setSheet()
    assertPositionKeptAfterOpening("計画5")
  }

  @Test
  fun `お出掛けの行から経路の詳細を開いて戻ると、シートの中は離れる前の位置のまま`() {
    setSheet()
    assertPositionKeptAfterOpening("訪問メモ11")
  }

  @Test
  fun `場所詳細の計画の行から開いて戻っても、シートの中は離れる前の位置のまま`() {
    setDetail()
    assertPositionKeptAfterOpening("計画5")
  }

  @Test
  fun `場所詳細のお出掛けの行から開いて戻っても、シートの中は離れる前の位置のまま`() {
    setDetail()
    assertPositionKeptAfterOpening("訪問メモ11")
  }

  @Test
  fun `シートを出したまま別の場所に切り替えると、先頭から始まる`() {
    setSheet()
    composeTestRule.onNodeWithText("訪問メモ11").performScrollTo()
    assertTrue(scrollPosition() > 0f)

    composeTestRule.onNodeWithText("場所2を開く").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("場所2").assertIsDisplayed()
    assertEquals(0f, scrollPosition())
  }

  @Test
  fun `戻って一覧が揃う前にもう一度戻るを押しても、保存していない変更を聞く`() {
    setSheet()
    composeTestRule.onNodeWithText("行きたい").performScrollTo().performClick()
    composeTestRule.onNodeWithText("計画0").performScrollTo().performClick()
    composeTestRule.onNodeWithText("別の画面").assertIsDisplayed()

    plansReady.value = false
    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitUntil { composeTestRule.onAllNodesWithText("場所1を開く").fetchSemanticsNodes().isNotEmpty() }
    Espresso.pressBack()

    composeTestRule.onNodeWithText("保存していない変更があります").assertIsDisplayed()
  }

  /** [rowText] の行を押して別の画面を開き、戻る。戻った直後は一覧がまだ無く、お出掛け → 計画の順に届く。 */
  private fun assertPositionKeptAfterOpening(rowText: String) {
    composeTestRule.onNodeWithText(rowText).performScrollTo()
    val before = scrollPosition()
    assertTrue("送れていない", before > 0f)
    composeTestRule.onNodeWithText(rowText).performClick()
    composeTestRule.onNodeWithText("別の画面").assertIsDisplayed()

    visitsReady.value = false
    plansReady.value = false
    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitForIdle()
    visitsReady.value = true
    composeTestRule.waitForIdle()
    plansReady.value = true
    composeTestRule.waitForIdle()

    assertEquals(before, scrollPosition())
    composeTestRule.onNodeWithText(rowText).assertIsDisplayed()
  }

  private fun scrollPosition(): Float = composeTestRule.onNode(hasScrollAction()).fetchSemanticsNode()
    .config[SemanticsProperties.VerticalScrollAxisRange].value()

  private fun setSheet() {
    setScreen {
      var target by rememberPlaceSheetTarget()
      Box(modifier = Modifier.fillMaxSize()) {
        Text("場所1を開く", modifier = Modifier.clickable { target = PlaceSheetTarget.Existing(uuid(1)) })
        Text("場所2を開く", modifier = Modifier.align(Alignment.TopEnd).clickable { target = PlaceSheetTarget.Existing(uuid(2)) })
        PlaceEditHost(
          placeEdit = placeEdit,
          target = target,
          onDismiss = { target = null },
          onRestoreTarget = { target = it },
          onAddStop = null,
          mainPlaceId = null,
          registerOptions = null,
          snackbarHostState = null,
          onOpenTrack = { navController.navigate("other") },
          onOpenPlan = { _, _ -> navController.navigate("other") },
          modifier = Modifier.align(Alignment.BottomCenter),
        )
      }
    }
    composeTestRule.onNodeWithText("場所1を開く").performClick()
    composeTestRule.waitForIdle()
  }

  private fun setDetail() {
    setScreen {
      PlaceDetailContent(
        item = item(uuid(1)),
        lists = rememberPlaceEditorLists(uuid(1), placeEdit::visitsFor, placeEdit::wishHistoryFor, placeEdit::plansFor),
        onBack = {},
        onOpenTrack = { navController.navigate("other") },
        onOpenPlan = { _, _ -> navController.navigate("other") },
        onDeleteRequest = {},
        placeEdit = placeEdit,
        registeredPlaces = MapRegisteredPlaces(places = emptyList(), shown = false, onToggle = {}, filter = MapPlaceFilter(), onFilterChange = {}),
        mapContent = {},
      )
    }
    composeTestRule.waitForIdle()
  }

  private fun setScreen(content: @Composable () -> Unit) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        navController = rememberNavController()
        NavHost(navController, startDestination = "map") {
          composable("map") { content() }
          composable("other") { Text("別の画面") }
        }
      }
    }
  }

  private fun item(id: Uuid) = PlaceListItem(
    place = PlaceView(id, if (id == uuid(1)) "場所1" else "場所2", 35.32, 139.55, null, null, null, null, null, Date(0), Date(0)),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = visits.size,
  )
}
