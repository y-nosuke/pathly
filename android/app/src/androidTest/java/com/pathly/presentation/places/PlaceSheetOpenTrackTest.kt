package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.PointOfInterest
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlaceVisit
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 「地図で選ぶ」「検索して登録」で登録済みの施設を選んだときのシートから、お出掛けの経路の詳細を開いて戻る
 * （→ docs/specs/places.md の「一覧と詳細」）。
 */
@RunWith(AndroidJUnit4::class)
class PlaceSheetOpenTrackTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val placeId = uuid(1)
  private val visitTrackId = uuid(21)
  private val wishTrackId = uuid(22)
  private val openedTracks = mutableListOf<Uuid>()
  private lateinit var navController: NavHostController

  private val item = PlaceListItem(
    place = PlaceView(placeId, "喫茶ひなた", 35.32, 139.55, null, null, null, null, null, Date(0), Date(0)),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 1,
    fulfilledWishCount = 1,
  )

  private val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
    override suspend fun registeredPlaceFor(facility: PickedFacility) = SameFacilityPlace(placeId, "喫茶ひなた")
    override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = flowOf(item)
    override fun visitsFor(placeId: Uuid): Flow<List<PlaceVisit>> = flowOf(
      listOf(PlaceVisit(uuid(11), visitTrackId, Date(0), "朝の散歩", Date(0), Date(60_000), note = "窓際の席")),
    )
    override fun wishHistoryFor(placeId: Uuid): Flow<List<WishHistoryEntry>> = flowOf(
      listOf(WishHistoryEntry(uuid(31), WishFulfillmentSource.STOP, Date(0), wishTrackId, "春の旅", Date(0), uuid(12), Date(0), Priority.MEDIUM)),
    )
  }

  @Test
  fun `地図で選ぶ・お出掛けの行から経路の詳細を開き、戻ると編集の途中のまま`() {
    setAddByMap()
    assertVisitOpensTrackAndReturns()
  }

  @Test
  fun `検索して登録・お出掛けの行から経路の詳細を開き、戻ると編集の途中のまま`() {
    setSearch()
    assertVisitOpensTrackAndReturns()
  }

  @Test
  fun `地図で選ぶ・行きたいの履歴からも経路の詳細を開く`() {
    setAddByMap()
    assertWishHistoryOpensTrack()
  }

  @Test
  fun `検索して登録・行きたいの履歴からも経路の詳細を開く`() {
    setSearch()
    assertWishHistoryOpensTrack()
  }

  private fun assertVisitOpensTrackAndReturns() {
    composeTestRule.onNodeWithTag("placeSave").assertIsNotEnabled()
    composeTestRule.onNodeWithText("行きたい").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("placeSave").assertIsEnabled()

    composeTestRule.onNodeWithText("窓際の席").performScrollTo().performClick()
    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
    composeTestRule.onNodeWithText("経路の詳細").assertIsDisplayed()
    assertEquals(listOf(visitTrackId), openedTracks)

    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
    composeTestRule.onNodeWithText("喫茶ひなた").assertIsDisplayed()
    composeTestRule.onNodeWithTag("placeSave").assertIsEnabled()
  }

  private fun assertWishHistoryOpensTrack() {
    composeTestRule.onNodeWithText("行きたいで1回行った", substring = true).performScrollTo().performClick()
    composeTestRule.onNodeWithTag("wishHistoryRow").performClick()
    composeTestRule.onNodeWithText("経路の詳細").assertIsDisplayed()
    assertEquals(listOf(wishTrackId), openedTracks)
  }

  private val openTrack: (Uuid) -> Unit = {
    openedTracks += it
    navController.navigate("track")
  }

  private fun setAddByMap() {
    setScreen {
      AddPlaceContent(
        onCancel = {},
        placeEdit = placeEdit,
        registeredPlaces = MapRegisteredPlaces(places = emptyList(), shown = false, onToggle = {}, filter = MapPlaceFilter(), onFilterChange = {}),
        onOpenTrack = openTrack,
        onOpenPlan = { _, _ -> },
        mapContent = { onSelect ->
          Text("施設", modifier = Modifier.clickable { onSelect(PlaceSheetTarget.NewPoi(PointOfInterest(LatLng(35.32, 139.55), "gp-1", "喫茶ひなた"))) })
        },
      )
    }
    // 地図のスロットは上のバーの下に隠れるので、タップの代わりに操作を直接呼ぶ。
    composeTestRule.onNodeWithText("施設").performSemanticsAction(SemanticsActions.OnClick)
    composeTestRule.waitForIdle()
  }

  private fun setSearch() {
    setScreen {
      SearchAddContent(
        search = SearchState(result = PlaceSearchResult("gp-1", "喫茶ひなた", null, null, 35.32, 139.55)),
        onQueryChange = {},
        onSelectPrediction = {},
        onBackToPredictions = {},
        onCancel = {},
        onRegister = { _, _, _, _, _, _, _, _ -> },
        placeEdit = placeEdit,
        onOpenTrack = openTrack,
        onOpenPlan = { _, _ -> },
        registeredPlaces = emptyList(),
        mapContent = {},
      )
    }
  }

  private fun setScreen(content: @Composable () -> Unit) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        navController = rememberNavController()
        NavHost(navController, startDestination = "add") {
          composable("add") { content() }
          composable("track") { Text("経路の詳細") }
        }
      }
    }
    composeTestRule.waitForIdle()
  }
}
