package com.pathly.presentation.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso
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
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanUsingPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.presentation.common.ListMapMode
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.plans.PlanDetailRegisterSheet
import com.pathly.presentation.plans.rememberPlanDetailScreenState
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所のシートを出す画面ごとに、シートの「開く・閉じる・戻る」がつながっているか
 * （→ docs/specs/places.md の「登録済みの施設を選んだらその場所を開く」）。「地図で選ぶ」「検索して登録」は、行きたいの履歴から
 * 経路の詳細を開けるかも見る（→ docs/specs/places.md の「一覧と詳細」）。
 *
 * シートの中の動きは入口によらず同じなので、ほかのテスト（[PlaceUnsavedChangesTest]・[PlaceSheetScrollTest] など）が共通の部品で
 * 見ている。ここは**画面が部品に渡し忘れていないか**を、画面の部品そのものを使って見る。場所のシートを出す画面を足したら、ここにも足す。
 */
@RunWith(AndroidJUnit4::class)
class PlaceSheetEntriesTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val placeId = uuid(1)
  private val opened = mutableListOf<String>()
  private lateinit var navController: NavHostController

  private val visits = List(12) {
    PlaceVisit(uuid(100 + it), uuid(200 + it), Date(0), null, Date(0), Date(60_000), note = "訪問メモ$it")
  }
  private val plans = List(6) {
    PlanUsingPlace(PlanSummary(PlanView(uuid(10 + it), "計画$it", null, null, 1, Date(0), Date(0)), placeCount = 1), listOf(1))
  }
  private val item = PlaceListItem(
    place = PlaceView(placeId, "喫茶ひなた", 35.32, 139.55, null, null, null, null, null, Date(0), Date(0)),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = visits.size,
    fulfilledWishCount = 1,
  )
  private val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
    override suspend fun registeredPlaceFor(facility: PickedFacility) = SameFacilityPlace(placeId, "喫茶ひなた")
    override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = flowOf(item)
    override fun visitsFor(placeId: Uuid): Flow<List<PlaceVisit>> = flowOf(visits)
    override fun plansFor(placeId: Uuid): Flow<List<PlanUsingPlace>> = flowOf(plans)
    override fun wishHistoryFor(placeId: Uuid): Flow<List<WishHistoryEntry>> = flowOf(
      listOf(WishHistoryEntry(uuid(31), WishFulfillmentSource.STOP, Date(0), uuid(22), "春の旅", Date(0), uuid(12), Date(0), Priority.MEDIUM)),
    )
  }
  private val poi = PlaceSheetTarget.NewPoi(PointOfInterest(LatLng(35.32, 139.55), "poi-1", "喫茶ひなた"))

  // ---- 場所タブの地図 ----

  @Test
  fun `場所タブの地図・お出掛けの行から経路の詳細を開き、戻ると同じ位置のまま`() {
    openPlacesMap()
    assertOpensAndReturns("訪問メモ11", "track:${uuid(211)}")
  }

  @Test
  fun `場所タブの地図・計画の行から計画の詳細を開き、戻ると同じ位置のまま`() {
    openPlacesMap()
    assertOpensAndReturns("計画5", "plan:${uuid(15)}")
  }

  @Test
  fun `場所タブの地図・変えたまま閉じる・戻ると聞き、変えていなければ聞かない`() {
    openPlacesMap()
    assertAsksOnlyWhenChanged(EXISTING, reopen = ::pick)
  }

  // ---- 地図で選ぶ ----

  @Test
  fun `地図で選ぶ・お出掛けの行から経路の詳細を開き、戻ると同じ位置のまま`() {
    openAddByMap()
    assertOpensAndReturns("訪問メモ11", "track:${uuid(211)}")
  }

  @Test
  fun `地図で選ぶ・計画の行から計画の詳細を開き、戻ると同じ位置のまま`() {
    openAddByMap()
    assertOpensAndReturns("計画5", "plan:${uuid(15)}")
  }

  @Test
  fun `地図で選ぶ・変えたまま閉じる・戻ると聞き、変えていなければ聞かない`() {
    openAddByMap()
    assertAsksOnlyWhenChanged(EXISTING, reopen = ::pick)
  }

  @Test
  fun `地図で選ぶ・行きたいの履歴からも経路の詳細を開く`() {
    openAddByMap()
    assertWishHistoryOpensTrack()
  }

  // ---- 検索して登録（閉じる・戻るは PlaceSearchUnsavedTest） ----

  @Test
  fun `検索して登録・お出掛けの行から経路の詳細を開き、戻ると同じ位置のまま`() {
    openSearch()
    assertOpensAndReturns("訪問メモ11", "track:${uuid(211)}")
  }

  @Test
  fun `検索して登録・計画の行から計画の詳細を開き、戻ると同じ位置のまま`() {
    openSearch()
    assertOpensAndReturns("計画5", "plan:${uuid(15)}")
  }

  @Test
  fun `検索して登録・行きたいの履歴からも経路の詳細を開く`() {
    openSearch()
    assertWishHistoryOpensTrack()
  }

  // ---- 計画の詳細（登録済みの施設でも登録のシートのままなので、お出掛け・計画の行は無い） ----

  @Test
  fun `計画の詳細・入力したまま閉じる・戻ると聞き、入力が無ければ聞かない`() {
    setScreen {
      val screen = rememberPlanDetailScreenState(initialRegisterDay = 1)
      Box(modifier = Modifier.fillMaxSize()) {
        Text("施設", modifier = Modifier.clickable { screen.placeSheetTarget = poi })
        PlanDetailRegisterSheet(PlanView(uuid(1), "鎌倉", null, null, 2, Date(0), Date(0)), screen, placeEdit, onRegister = {})
      }
    }
    pick()
    composeTestRule.onNodeWithText("お出掛け", substring = true).assertDoesNotExist()
    assertAsksOnlyWhenChanged(NEW, reopen = ::pick)
  }

  // ---- 確かめること ----

  private class Sheet(val closeLabel: String, val title: String)

  /** [row] を押すと [destination] が開き、戻ると同じシートが同じ位置で、保存していない入力も残ったまま出ている。 */
  private fun assertOpensAndReturns(row: String, destination: String) {
    typeMemo()
    composeTestRule.onNodeWithText(row).performScrollTo()
    val before = scrollPosition()
    assertTrue("送れていない", before > 0f)

    composeTestRule.onNodeWithText(row).performClick()
    composeTestRule.onNodeWithText("別の画面").assertIsDisplayed()
    assertEquals(listOf(destination), opened)

    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText(row).assertIsDisplayed()
    assertEquals(before, scrollPosition())
    composeTestRule.onNodeWithText(TYPED).assertExists()
  }

  private fun assertWishHistoryOpensTrack() {
    composeTestRule.onNodeWithText("行きたいで1回行った", substring = true).performScrollTo().performClick()
    composeTestRule.onNodeWithTag("wishHistoryRow").performClick()
    composeTestRule.onNodeWithText("別の画面").assertIsDisplayed()
    assertEquals(listOf("track:${uuid(22)}"), opened)
  }

  /** 閉じるボタンとシステムの戻るのどちらも、変えていれば聞き（［編集を続ける］で残り、［破棄］で閉じる）、変えていなければ聞かずに閉じる。 */
  private fun assertAsksOnlyWhenChanged(sheet: Sheet, reopen: () -> Unit) {
    val leaves = listOf<() -> Unit>({ composeTestRule.onNodeWithText(sheet.closeLabel).performClick() }, { Espresso.pressBack() })
    leaves.forEach { leave ->
      leave()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("unsavedDiscard").assertDoesNotExist()
      composeTestRule.onNodeWithText(MEMO).assertDoesNotExist()

      reopen()
      typeMemo()
      leave()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithText(sheet.title).assertIsDisplayed()
      composeTestRule.onNodeWithTag("unsavedKeepEditing").performClick()
      composeTestRule.onNodeWithText(TYPED).assertExists()

      leave()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("unsavedDiscard").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithText(MEMO).assertDoesNotExist()
      reopen()
    }
  }

  /** メモに入れる。キーボードを出すと、閉じ切る前の「戻る」をキーボードが受けてしまうので、フォーカスせずに入れる。 */
  private fun typeMemo() {
    composeTestRule.onNodeWithText(MEMO).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(TYPED)) }
    composeTestRule.waitForIdle()
  }

  /** 場所の編集のスクロールの位置（地図に重ねた見出しなど、ほかのスクロールと区別する）。 */
  private fun scrollPosition(): Float = composeTestRule.onNode(hasScrollAction() and hasAnyDescendant(hasText(MEMO))).fetchSemanticsNode()
    .config[SemanticsProperties.VerticalScrollAxisRange].value()

  // ---- 画面 ----

  /** 地図の代わりに置いた「施設」を押す。地図のスロットは上に重ねたものの下に隠れるので、タップの代わりに操作を直接呼ぶ。 */
  private fun pick() {
    composeTestRule.onNodeWithText("施設").performSemanticsAction(SemanticsActions.OnClick)
    composeTestRule.waitForIdle()
  }

  private val openTrack: (Uuid) -> Unit = {
    opened += "track:$it"
    navController.navigate("other")
  }
  private val openPlan: (Uuid, Uuid?) -> Unit = { planId, _ ->
    opened += "plan:$planId"
    navController.navigate("other")
  }

  private fun openPlacesMap() {
    var state by mutableStateOf(PlacesState(items = listOf(item), viewMode = ListMapMode.MAP))
    setScreen {
      PlacesListContent(
        state = state,
        onAddByMap = {},
        onAddBySearch = {},
        onClearFilters = {},
        onResetListOptions = {},
        onNameQueryChange = {},
        onWishlistFilterChange = {},
        onVisitedFilterChange = {},
        onToggleCategoryFilter = {},
        onClearCategoryFilter = {},
        onToggleRegionFilter = {},
        onClearRegionFilter = {},
        onSortChange = {},
        onSortDescendingChange = {},
        onGroupingChange = {},
        onToggleGroup = {},
        onViewModeChange = { state = state.copy(viewMode = it) },
        onControlsCollapsedChange = {},
        onItemClick = {},
        onToggleWishlist = {},
        statsExpanded = false,
        onStatsExpandedChange = {},
        onFetchRegion = { _, _ -> null },
        placeEdit = placeEdit,
        onOpenTrack = openTrack,
        onOpenPlan = openPlan,
        mapContent = { onSelect -> Text("施設", modifier = Modifier.clickable { onSelect(poi) }) },
      )
    }
    pick()
  }

  private fun openAddByMap() {
    setScreen {
      AddPlaceContent(
        onCancel = {},
        placeEdit = placeEdit,
        registeredPlaces = MapRegisteredPlaces(places = emptyList(), shown = false, onToggle = {}, filter = MapPlaceFilter(), onFilterChange = {}),
        onOpenTrack = openTrack,
        onOpenPlan = openPlan,
        mapContent = { onSelect -> Text("施設", modifier = Modifier.clickable { onSelect(poi) }) },
      )
    }
    pick()
  }

  private fun openSearch() = setScreen {
    SearchAddContent(
      search = SearchState(result = PlaceSearchResult("gp-1", "喫茶ひなた", null, null, 35.32, 139.55)),
      onQueryChange = {},
      onSelectPrediction = {},
      onBackToPredictions = {},
      onCancel = {},
      onRegister = { _, _, _, _, _, _, _, _ -> },
      placeEdit = placeEdit,
      onOpenTrack = openTrack,
      onOpenPlan = openPlan,
      registeredPlaces = emptyList(),
      mapContent = {},
    )
  }

  private fun setScreen(content: @Composable () -> Unit) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        navController = rememberNavController()
        NavHost(navController, startDestination = "entry") {
          composable("entry") { content() }
          composable("other") { Text("別の画面") }
        }
      }
    }
    composeTestRule.waitForIdle()
  }

  private companion object {
    const val MEMO = "メモ（任意）"
    const val TYPED = "窓際の席"
    val EXISTING = Sheet(closeLabel = "閉じる", title = "保存していない変更があります")
    val NEW = Sheet(closeLabel = "やめる", title = "登録していない入力があります")
  }
}
