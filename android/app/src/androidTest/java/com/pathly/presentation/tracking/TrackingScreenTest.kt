package com.pathly.presentation.tracking

import android.Manifest
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pathly.domain.gateway.MapRegion
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanSummary
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.presentation.history.SameFacilityReview
import com.pathly.presentation.places.PlaceDeleteUndo
import com.pathly.presentation.places.PlaceEditActions
import com.pathly.presentation.stops.ADD_STOP_TOOLBAR_TAG
import com.pathly.presentation.stops.ManualStopActions
import com.pathly.presentation.stops.StopEditActions
import com.pathly.testing.n
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class TrackingScreenTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private lateinit var mockOnRequestPermission: () -> Unit
  private lateinit var mockViewModel: TrackingViewModel
  private lateinit var overlayViewModel: TrackOverlayViewModel
  private lateinit var planLinkPromptViewModel: PlanLinkPromptViewModel
  private lateinit var planCompletePromptViewModel: PlanCompletePromptViewModel
  private lateinit var planOverlayViewModel: PlanOverlayViewModel
  private lateinit var plansFlow: MutableStateFlow<List<PlanSummary>>
  private lateinit var planDetails: MutableMap<Uuid, PlanDetail>
  private lateinit var uiStateFlow: MutableStateFlow<TrackingState>
  private lateinit var recordingFlow: MutableStateFlow<RecordingControlState>
  private lateinit var recordingControl: RecordingControl
  private lateinit var mapPlaces: TrackingMapPlaces
  private lateinit var mapSearch: TrackingMapSearchActions
  private lateinit var placeEdit: PlaceEditActions
  private lateinit var regionMarkers: RegionMarkerActions
  private lateinit var stopEdit: StopEditActions
  private lateinit var manualStop: ManualStopActions
  private lateinit var unresolvedCountFlow: MutableStateFlow<Int>

  @Before
  fun setup() {
    // 全画面マップの isMyLocationEnabled が権限を要求するため、事前に付与しておく
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val packageName = instrumentation.targetContext.packageName
    instrumentation.uiAutomation.grantRuntimePermission(
      packageName,
      Manifest.permission.ACCESS_FINE_LOCATION,
    )
    instrumentation.uiAutomation.grantRuntimePermission(
      packageName,
      Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    mockOnRequestPermission = mockk(relaxed = true)
    mockViewModel = mockk(relaxed = true)
    overlayViewModel = TrackOverlayViewModel(mockk(relaxed = true), mockk(relaxed = true))
    planLinkPromptViewModel = PlanLinkPromptViewModel(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
    planCompletePromptViewModel = PlanCompletePromptViewModel(mockk(relaxed = true), mockk(relaxed = true))
    // 地図に重ねる計画。計画の一覧と中身は本物の値で返す（テストごとに足す）。
    plansFlow = MutableStateFlow(emptyList())
    planDetails = mutableMapOf()
    val planRepository = mockk<PlanQueries>(relaxed = true)
    io.mockk.every { planRepository.observePlans() } returns plansFlow
    io.mockk.every { planRepository.observeDatedPlans() } returns plansFlow.map { list -> list.map { it.plan }.filter { it.startDate != null } }
    coEvery { planRepository.loadPlan(any()) } answers { planDetails[firstArg()] }
    planOverlayViewModel = PlanOverlayViewModel(planRepository)

    uiStateFlow = MutableStateFlow(TrackingState())
    io.mockk.every { mockViewModel.uiState } returns uiStateFlow
    // 記録の開始・停止・復帰の部品。状態はテストごとに変える。
    recordingFlow = MutableStateFlow(RecordingControlState(hasLocationPermission = true, isTracking = false))
    recordingControl = mockk(relaxed = true)
    io.mockk.every { recordingControl.state } returns recordingFlow
    io.mockk.every { mockViewModel.recording } returns recordingControl
    // 地図の「登録済みの場所」（ボタン列が毎回受け取るので、本物の値を返す）。
    mapPlaces = mockk(relaxed = true)
    io.mockk.every { mapPlaces.show } returns MutableStateFlow(false)
    io.mockk.every { mapPlaces.places } returns MutableStateFlow(emptyList())
    io.mockk.every { mapPlaces.filter } returns MutableStateFlow(MapPlaceFilter())
    io.mockk.every { mockViewModel.mapPlaces } returns mapPlaces
    // 場所の編集・立ち寄りの手動追加の部品。確認待ち・取り消しは出していない状態にする。
    placeEdit = mockk(relaxed = true)
    io.mockk.every { placeEdit.nearbyRegisterPrompt } returns MutableStateFlow(null)
    io.mockk.every { placeEdit.deleteUndo } returns MutableStateFlow(PlaceDeleteUndo())
    // 検索で選んだ施設は未登録（登録済みなら登録のシートでなくその場所の編集が開く）。
    io.mockk.coEvery { placeEdit.registeredPlaceFor(any()) } returns null
    io.mockk.every { mockViewModel.placeEdit } returns placeEdit
    manualStop = mockk(relaxed = true)
    io.mockk.every { manualStop.nearbyStopPrompt } returns MutableStateFlow(null)
    io.mockk.every { mockViewModel.manualStop } returns manualStop
    // 記録中の経路の立ち寄りを直す部品。場所の未取得・同じ施設の確認待ちは無い状態にする（テストごとに変える）。
    stopEdit = mockk(relaxed = true)
    unresolvedCountFlow = MutableStateFlow(0)
    io.mockk.every { stopEdit.unresolvedCount } returns unresolvedCountFlow
    io.mockk.every { stopEdit.sameFacilityPending } returns MutableStateFlow(emptyList())
    io.mockk.every { stopEdit.sameFacilityDialogOpen } returns MutableStateFlow(false)
    io.mockk.every { stopEdit.sameFacilityReview(any(), any()) } returns SameFacilityReview()
    io.mockk.every { mockViewModel.stopEdit } returns stopEdit
    // 地域の目印は本物（チップの増減・選び直し・上限を画面で確かめるため）。
    regionMarkers = RegionMarkerActions()
    io.mockk.every { mockViewModel.regionMarkers } returns regionMarkers
    // 検索窓。「場所｜地域」の選んだほうは本物の流れで持つ（切り替え・開き直しを画面で確かめるため）。
    mapSearch = mockk(relaxed = true)
    val mapSearchMode = MutableStateFlow(MapSearchMode.Place)
    io.mockk.every { mapSearch.mode } returns mapSearchMode
    io.mockk.every { mapSearch.setMode(any()) } answers { mapSearchMode.value = firstArg() }
    io.mockk.every { mockViewModel.mapSearch } returns mapSearch
  }

  @Test
  fun trackingScreen_noPermission_showsPermissionRequest() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText("位置情報の権限が必要です")
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithText("GPS記録機能を使用するため、位置情報へのアクセスを許可してください。")
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithText("位置情報を許可")
      .assertIsDisplayed()
      .assertHasClickAction()
  }

  @Test
  fun trackingScreen_permissionButton_triggersCallback() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText("位置情報を許可")
      .performClick()

    verify { mockOnRequestPermission() }
  }

  @Test
  fun trackingScreen_hasPermissionNotTracking_showsStartButton() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithContentDescription("記録開始")
      .assertIsDisplayed()
      .assertHasClickAction()

    // 権限オーバーレイは表示されない
    composeTestRule
      .onNodeWithText("位置情報を許可")
      .assertDoesNotExist()
  }

  @Test
  fun trackingScreen_startButton_triggersViewModel() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithContentDescription("記録開始")
      .performClick()

    verify { recordingControl.start() }
  }

  @Test
  fun trackingScreen_tracking_showsStopButtonAndStatus() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithContentDescription("記録停止")
      .assertIsDisplayed()
      .assertHasClickAction()

    composeTestRule
      .onNodeWithText("記録中", substring = true)
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithText("移動距離")
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithText("地点数")
      .assertIsDisplayed()
  }

  @Test
  fun trackingScreen_stopButton_triggersViewModel() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 停止は誤爆防止の確認ダイアログを挟むので、FAB だけでは停止しない。
    composeTestRule
      .onNodeWithContentDescription("記録停止")
      .performClick()
    composeTestRule
      .onNodeWithTag("stopTrackingConfirm")
      .performClick()

    verify { recordingControl.stop() }
  }

  @Test
  fun trackingScreen_withError_showsErrorMessage() {
    val errorMessage = "GPS信号を受信できません"
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    uiStateFlow.value = TrackingState(errorMessage = errorMessage)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText(errorMessage)
      .assertIsDisplayed()

    // エラーがあっても記録ボタンは表示される
    composeTestRule
      .onNodeWithContentDescription("記録開始")
      .assertIsDisplayed()
  }

  @Test
  fun trackingScreen_stateChanges_updatesReactively() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithContentDescription("記録開始")
      .assertIsDisplayed()

    composeTestRule.runOnUiThread {
      recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    }

    composeTestRule
      .onNodeWithContentDescription("記録停止")
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithContentDescription("記録開始")
      .assertDoesNotExist()
  }

  @Test
  fun trackingScreen_permissionGranted_hidesPermissionOverlay() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText("位置情報を許可")
      .assertIsDisplayed()

    composeTestRule.runOnUiThread {
      recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    }

    composeTestRule
      .onNodeWithContentDescription("記録開始")
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithText("位置情報を許可")
      .assertDoesNotExist()
  }

  @Test
  fun trackingScreen_searchAndRegister_selectingPredictionOpensPlaceSheet() {
    coEvery { mapSearch.predictPlaces(any(), any()) } returns
      listOf(PlacePrediction(placeId = "p1", primaryText = "テスト喫茶", secondaryText = "東京都千代田区"))
    coEvery { placeEdit.fetchPlaceResult("p1") } returns
      PlaceSearchResult(
        googlePlaceId = "p1",
        name = "テスト喫茶",
        address = "東京都千代田区",
        category = null,
        latitude = 35.68,
        longitude = 139.76,
      )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 地図の上の入口で検索窓を開く（検索のセッションを始める）。窓と重なる上端の入口は隠れる。
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    composeTestRule.onNodeWithTag("trackingPlaceSearch").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).assertDoesNotExist()
    verify { mapSearch.start() }

    // 窓を開くと「場所」で探す（窓の下の切り替えは「場所」が選ばれている）。
    composeTestRule.onNodeWithTag(MODE_PLACE).assertIsSelected()
    composeTestRule.onNodeWithTag(MODE_REGION).assertIsNotSelected()

    // 施設の候補は「登録」の 1 行だけ（地域へ移動は出ない）。選ぶと、検索窓を閉じて場所シートで登録へ進む。
    composeTestRule.onNodeWithTag("trackingPlaceSearchField").performTextInput("テスト")
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText("東京都千代田区").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag(MOVE_ROW).assertDoesNotExist()
    composeTestRule.onNodeWithTag(REGISTER_ROW).assertIsDisplayed().assert(hasText("登録"))
    composeTestRule.onNodeWithTag(REGISTER_ROW).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("trackingPlaceSearch").fetchSemanticsNodes().isEmpty()
    }
    // 場所シート（POI タップと同じ）が出る。登録のボタンはシートの下のほうにあるので、在ることだけを見る。
    composeTestRule.onNodeWithText("登録").assertExists()
  }

  @Test
  fun trackingScreen_searchAndRegister_closeReturnsToMap() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    composeTestRule.onNodeWithContentDescription("検索を閉じる").performClick()
    composeTestRule.onNodeWithTag("trackingPlaceSearch").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("記録開始").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_jumpToRegion_selectingPredictionClosesSearch() {
    stubRegions()
    setTrackingContent()

    // 検索窓を開く（施設と地域の共通の窓）。
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    composeTestRule.onNodeWithTag("trackingPlaceSearch").assertIsDisplayed()
    verify { mapSearch.start() }

    // 「地域へ移動」の行を選ぶと、その範囲を引いて窓を閉じる（場所シートは出さない＝登録はしない）。
    selectRegion(query = "札幌", openSearch = false)
    coVerify { mapSearch.fetchRegion("r1") }
    coVerify(exactly = 0) { placeEdit.fetchPlaceResult(any()) }
    composeTestRule.onNodeWithText("登録").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).assertIsDisplayed()

    // 目印がある間は地名のチップを出す。地名を押しても目印は残る（地図を寄せ直すだけ）。
    composeTestRule.onNodeWithTag("regionMarkerChip").assertIsDisplayed()
    composeTestRule.onNodeWithText("札幌市").performClick()
    composeTestRule.onNodeWithTag("regionMarkerChip").assertIsDisplayed()

    // 検索窓を開いている間も、どの地域を出しているかが見えるよう同じ位置に残す（入口は窓に替わる）。
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).assertDoesNotExist()
    composeTestRule.onNodeWithTag("regionMarkerChip").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("検索を閉じる").performClick()
    composeTestRule.onNodeWithTag("regionMarkerChip").assertIsDisplayed()

    // 記録中も、上の下で記録中のピルと並んで出る（記録中の操作は下のシート）。
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    composeTestRule.onNodeWithContentDescription("地図で指して足す").assertIsDisplayed()
    composeTestRule.onNodeWithTag("regionMarkerChip").assertIsDisplayed()

    // × で目印ごとチップが消える。
    composeTestRule.onNodeWithContentDescription("札幌市の目印を外す").performClick()
    composeTestRule.onNodeWithTag("regionMarkerChip").assertDoesNotExist()
  }

  @Test
  fun trackingScreen_search_switchingModeResearchesWithTheSameWords() {
    stubRegions()
    coEvery { placeEdit.fetchPlaceResult("r2") } returns
      PlaceSearchResult(
        googlePlaceId = "r2",
        name = "北九州市",
        address = "福岡県北九州市",
        category = null,
        latitude = 33.88,
        longitude = 130.88,
      )
    setTrackingContent()

    // 「場所」で探すと、地域の候補も「場所として登録」の 1 行だけ（地域へ移動は出ない）。
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    composeTestRule.onNodeWithTag("trackingPlaceSearchField").performTextInput("北九州")
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(REGISTER_ROW).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onAllNodesWithText("北九州市").assertCountEquals(1)
    composeTestRule.onNodeWithTag(REGISTER_ROW).assert(hasText("場所として登録"))
    composeTestRule.onNodeWithTag(MOVE_ROW).assertDoesNotExist()
    coVerify(exactly = 0) { mapSearch.predictRegions(any(), any()) }

    // 「地域」に切り替えると、打ってある言葉のまま地域に絞って探し直し、「地域へ移動」の 1 行になる。窓の文言も替わる。
    composeTestRule.onNodeWithTag(MODE_REGION).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(MOVE_ROW).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag(MODE_REGION).assertIsSelected()
    coVerify { mapSearch.predictRegions("北九州", any()) }
    composeTestRule.onAllNodesWithText("北九州市").assertCountEquals(1)
    composeTestRule.onNodeWithTag(MOVE_ROW).assert(hasText("地域へ移動"))
    composeTestRule.onNodeWithTag(REGISTER_ROW).assertDoesNotExist()

    // 「場所」に戻して「場所として登録」を選ぶと、地域へは移さずに場所シートで登録へ進む。
    composeTestRule.onNodeWithTag(MODE_PLACE).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(REGISTER_ROW).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag(REGISTER_ROW).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("trackingPlaceSearch").fetchSemanticsNodes().isEmpty()
    }
    coVerify { placeEdit.fetchPlaceResult("r2") }
    coVerify(exactly = 0) { mapSearch.fetchRegion(any()) }
    composeTestRule.onNodeWithTag("regionMarkerChip").assertDoesNotExist()
    composeTestRule.onNodeWithText("登録").assertExists()
  }

  @Test
  fun trackingScreen_jumpToRegion_multipleChipsSwitchAndRemoveOneByOne() {
    stubRegions()
    setTrackingContent()

    // 2 つ目の地域を選ぶとチップが増え、最後に移した地域のチップが選ばれた見た目になる。2 つ以上で「すべて外す」が出る。
    selectRegion(query = "札幌")
    composeTestRule.onNodeWithText("すべて外す").assertDoesNotExist()
    // 開き直すと、前に選んだ「地域」のまま（はじめは「場所」）。
    assertEquals(MapSearchMode.Region, mapSearch.mode.value)
    composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    composeTestRule.onNodeWithTag(MODE_REGION).assertIsSelected()
    composeTestRule.onNodeWithContentDescription("検索を閉じる").performClick()
    selectRegion(query = "北九州")
    composeTestRule.onAllNodesWithTag("regionMarkerChip").assertCountEquals(2)
    composeTestRule.onNodeWithText("すべて外す").assertIsDisplayed()
    chip("北九州市").assertIsSelected()
    chip("札幌市").assertIsNotSelected()

    // チップの地名のタップで、その地域へ行き来する。
    composeTestRule.onNodeWithText("札幌市").performClick()
    chip("札幌市").assertIsSelected()
    chip("北九州市").assertIsNotSelected()

    // 出している地域を選び直しても増えず、範囲も引き直さない（その地域へ移るだけ）。
    selectRegion(query = "北九州")
    composeTestRule.onAllNodesWithTag("regionMarkerChip").assertCountEquals(2)
    chip("北九州市").assertIsSelected()
    coVerify(exactly = 1) { mapSearch.fetchRegion("r2") }

    // × でその地域だけを外す。1 つになると「すべて外す」は消える。
    composeTestRule.onNodeWithContentDescription("北九州市の目印を外す").performClick()
    composeTestRule.onAllNodesWithTag("regionMarkerChip").assertCountEquals(1)
    composeTestRule.onNodeWithText("札幌市").assertIsDisplayed()
    composeTestRule.onNodeWithText("すべて外す").assertDoesNotExist()
  }

  @Test
  fun trackingScreen_jumpToRegion_sixthAndLaterFoldIntoOneChip() {
    stubRegions()
    // 縦に出す数まで出しておく。
    repeat(VISIBLE_REGION_CHIPS) { i ->
      regionMarkers.show(RegionMarker("p$i", "地域$i", 35.0, 139.0, GeoBounds(34.9, 138.9, 35.1, 139.1)))
    }
    setTrackingContent()
    composeTestRule.onAllNodesWithTag("regionMarkerChip").assertCountEquals(VISIBLE_REGION_CHIPS)
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").assertDoesNotExist()

    // 6 つ目を選ぶと、縦のチップは増えず「他 1 件」にまとまる。今見ている地域がその中なので、まとめを塗りつぶす。
    selectRegion(query = "札幌")
    assertEquals(VISIBLE_REGION_CHIPS + 1, regionMarkers.state.value.markers.size)
    composeTestRule.onAllNodesWithTag("regionMarkerChip").assertCountEquals(VISIBLE_REGION_CHIPS)
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").assertIsDisplayed().assertIsSelected()
    composeTestRule.onNodeWithText("他 1件").assertIsDisplayed()

    // 縦のチップへ移ると、まとめの塗りつぶしは外れる。
    composeTestRule.onNodeWithText("地域0").performClick()
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").assertIsNotSelected()

    // まとめのメニューから選ぶと、その地域へ移り、まとめを塗りつぶす。
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").performClick()
    composeTestRule.onNodeWithText("札幌市").performClick()
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").assertIsSelected()
    assertEquals("r1", regionMarkers.state.value.focusedPlaceId)

    // メニューの × でその地域を外すと、まとめごと消える。
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").performClick()
    composeTestRule.onNodeWithContentDescription("札幌市の目印を外す").performClick()
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").assertDoesNotExist()
    assertEquals(VISIBLE_REGION_CHIPS, regionMarkers.state.value.markers.size)

    // 「すべて外す」（縦の並びのいちばん上）でまとめて外す。
    composeTestRule.onNodeWithText("すべて外す").performClick()
    composeTestRule.onNodeWithTag("regionMarkerChip").assertDoesNotExist()
    composeTestRule.onNodeWithText("すべて外す").assertDoesNotExist()
  }

  @Test
  fun trackingScreen_jumpToRegion_dragReordersChipsAndMovesInAndOutOfTheFolded() {
    repeat(VISIBLE_REGION_CHIPS + 2) { i ->
      regionMarkers.show(RegionMarker("p$i", "地域$i", 35.0, 139.0, GeoBounds(34.9, 138.9, 35.1, 139.1)))
    }
    setTrackingContent()
    fun order() = regionMarkers.state.value.markers.map { it.placeId }
    val pitch = chip("地域1").fetchSemanticsNode().boundsInRoot.top - chip("地域0").fetchSemanticsNode().boundsInRoot.top

    // 縦にドラッグして（長押しは要らない）、2 つ下のチップの中心を越えて離すと、そこへ移る。離しても寄せ直しにはならない（塗りつぶしはそのまま）。
    chip("地域0").dragBy(pitch * 2.3f)
    assertEquals(listOf("p1", "p2", "p0", "p3", "p4", "p5", "p6"), order())
    assertEquals("p6", regionMarkers.state.value.focusedPlaceId)

    // 横に動かしても並びは変わらない。
    chip("地域3").performTouchInput { swipeRight(startX = centerX, endX = centerX + 200f) }
    assertEquals(listOf("p1", "p2", "p0", "p3", "p4", "p5", "p6"), order())
    // 軽いタップは今までどおり寄せ直し（並びは変わらない）。
    composeTestRule.onNodeWithText("地域3").performClick()
    assertEquals(listOf("p1", "p2", "p0", "p3", "p4", "p5", "p6"), order())
    assertEquals("p3", regionMarkers.state.value.focusedPlaceId)

    // 「すべて外す」の上へは行かない（いちばん上に止まる）。
    chip("地域3").dragBy(-pitch * 10)
    assertEquals(listOf("p3", "p1", "p2", "p0", "p4", "p5", "p6"), order())

    // 「他 N 件」に重ねて離すと、吸い込まれてまとめの最後に入り、まとめの先頭（地域5）が 5 つ目に上がる。
    chip("地域1").dragBy(pitch * 10)
    assertEquals(listOf("p3", "p2", "p0", "p4", "p5", "p6", "p1"), order())
    chip("地域5").assertIsDisplayed()
    composeTestRule.onNodeWithText("他 2件").assertIsDisplayed()

    // まとめのメニューの「上に出す」で 5 つ目に出し、5 つ目だった地域はまとめの最後へ。メニューは開いたまま。
    composeTestRule.onNodeWithTag("regionMarkerFoldedChip").performClick()
    composeTestRule.onNodeWithContentDescription("地域6を上に出す").performClick()
    assertEquals(listOf("p3", "p2", "p0", "p4", "p6", "p1", "p5"), order())
    composeTestRule.onNodeWithContentDescription("地域5を上に出す").assertIsDisplayed()
    Espresso.pressBack()

    // 読み上げでは、地名（読み上げで止まるところ）の操作で動かす。
    composeTestRule.onNodeWithText("地域2").performCustomAction("上へ移す")
    assertEquals(listOf("p2", "p3", "p0", "p4", "p6", "p1", "p5"), order())
    composeTestRule.onNodeWithText("地域6").performCustomAction("まとめに入れる")
    assertEquals(listOf("p2", "p3", "p0", "p4", "p1", "p5", "p6"), order())
  }

  /** 読み上げの操作（[label]）を実行する。 */
  private fun SemanticsNodeInteraction.performCustomAction(label: String) {
    val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
    composeTestRule.runOnIdle { action.action() }
    // まとめに入れる操作は画面の側で順に進める（コルーチン）ので、終わるまで待つ。
    composeTestRule.waitForIdle()
  }

  /** 触れてすぐ、少しずつ [dy]（px）だけ縦に動かして離す。 */
  private fun SemanticsNodeInteraction.dragBy(dy: Float) {
    performTouchInput {
      down(center)
      val steps = 20
      repeat(steps) { moveBy(Offset(0f, dy / steps)) }
      up()
    }
    composeTestRule.waitForIdle()
  }

  /** 地名の候補（札幌・北九州。地域）と、その範囲を返すようにする。 */
  private fun stubRegions() {
    val regionPredictions: (String) -> List<PlacePrediction> = { query ->
      when {
        query.startsWith("札幌") -> listOf(PlacePrediction(placeId = "r1", primaryText = "札幌市", secondaryText = "北海道", isRegion = true))
        query.startsWith("北九州") -> listOf(PlacePrediction(placeId = "r2", primaryText = "北九州市", secondaryText = "福岡県", isRegion = true))
        else -> emptyList()
      }
    }
    coEvery { mapSearch.predictPlaces(any(), any()) } answers { regionPredictions(firstArg()) }
    coEvery { mapSearch.predictRegions(any(), any()) } answers { regionPredictions(firstArg()) }
    coEvery { mapSearch.fetchRegion("r1") } returns
      MapRegion(placeId = "sapporo", bounds = GeoBounds(42.9, 141.2, 43.2, 141.5), latitude = 43.06, longitude = 141.35)
    coEvery { mapSearch.fetchRegion("r2") } returns
      MapRegion(placeId = "kitakyushu", bounds = GeoBounds(33.7, 130.6, 34.0, 131.0), latitude = 33.88, longitude = 130.88)
  }

  private fun setTrackingContent() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }
  }

  /** 検索窓を「地域」に切り替えて [query] を打ち、「地域へ移動」の行を選んで窓が閉じるまで待つ。 */
  private fun selectRegion(query: String, openSearch: Boolean = true) {
    if (openSearch) composeTestRule.onNodeWithContentDescription(SEARCH_ENTRY).performClick()
    // 前に「地域」を選んでいれば「地域」で開く（選び直しても変わらない）。
    composeTestRule.onNodeWithTag(MODE_REGION).performClick()
    composeTestRule.onNodeWithTag("trackingPlaceSearchField").performTextInput(query)
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(MOVE_ROW).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag(MOVE_ROW).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("trackingPlaceSearch").fetchSemanticsNodes().isEmpty()
    }
  }

  /** 地名 [name] の地域のチップ。 */
  private fun chip(name: String) = composeTestRule.onNode(hasTestTag("regionMarkerChip") and hasAnyDescendant(hasText(name)))

  @Test
  fun trackingScreen_recordSheet_hideAlsoHidesStopAndRestoreBringsItBack() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 記録中は、脇役の操作が地図に浮かぶツールバーに並ぶ。
    composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("地図で指して足す").assertIsDisplayed()

    // 停止はシートの中にある。畳むと一緒に隠れ、戻すボタンだけが残る（地図の上に丸は無い）。
    composeTestRule.onNodeWithContentDescription("シートを畳む").performClick()
    composeTestRule.onNodeWithContentDescription("記録停止").assertIsNotDisplayed()
    composeTestRule.onNodeWithText("▲ 記録中", substring = true).performClick()
    composeTestRule.onNodeWithContentDescription("記録停止").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_addStopToolbar_floatsAboveSheetAtEveryDetent() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    uiStateFlow.value = uiStateFlow.value.copy(stops = listOf(stop(id = uuid(1), name = "動物園", minutesFromStart = 0)))
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }
    val toolbar = composeTestRule.onNodeWithTag(ADD_STOP_TOOLBAR_TAG)

    // ツールバーはシートの外（上）に浮かぶ。ボタンがシートの中の停止より上にある（ツールバーの枠はシートの高さぶんの下の余白を含む）。
    fun assertAboveSheet() {
      toolbar.assertIsDisplayed()
      val bar = composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").fetchSemanticsNode().boundsInRoot
      val stopButton = composeTestRule.onNodeWithContentDescription("記録停止").fetchSemanticsNode().boundsInRoot
      assert(bar.bottom <= stopButton.top) { "ツールバーがシートに重なっている: $bar, $stopButton" }
    }

    // ハーフ。シートの中に「立ち寄りを足す」の段は無い。
    assertAboveSheet()
    composeTestRule.onNodeWithText("立ち寄りを\n足す").assertDoesNotExist()

    // 地図で指すと「やめる」に替わり、フルに広げても見えていて押せる。押すとモードが終わる。
    composeTestRule.onNodeWithContentDescription("地図で指して足す").performClick()
    composeTestRule.onNode(
      SemanticsMatcher("シートを広げる") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "シートを広げる" },
    ).performClick()
    composeTestRule.waitForIdle()
    assertAboveSheet()
    composeTestRule.onNodeWithContentDescription("地図で指すのをやめる").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithContentDescription("地図で指して足す").assertIsDisplayed()

    // 畳んでも、戻すボタンの上に残る。
    composeTestRule.onNodeWithContentDescription("シートを畳む").performClick()
    composeTestRule.waitForIdle()
    toolbar.assertIsDisplayed()

    // 長押しで元の名前の吹き出しが出る（読み上げも元の名前 = contentDescription）。
    composeTestRule.onNodeWithContentDescription("地図で指して足す").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("地図で指して足す").assertIsDisplayed()

    // 停止中（記録していない）は出さない。
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    composeTestRule.waitForIdle()
    toolbar.assertDoesNotExist()
  }

  @Test
  fun trackingScreen_recordSheet_startAndStopAreInsideSheet() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 停止中は、シートの中の「記録を始める」で始める。
    composeTestRule.onNode(hasContentDescription("記録開始") and hasAnyAncestor(hasTestTag("trackingRecordSheet")))
      .assertIsDisplayed()
      .performClick()
    verify { recordingControl.start() }

    // 記録中は、シートの情報の段の停止。押すと確認ダイアログが出る（すぐには止めない）。
    recordingFlow.value = recordingFlow.value.copy(isTracking = true)
    composeTestRule.onNode(hasContentDescription("記録停止") and hasAnyAncestor(hasTestTag("trackingRecordSheet")))
      .assertIsDisplayed()
      .performClick()
    verify(exactly = 0) { recordingControl.stop() }
  }

  @Test
  fun trackingScreen_recordSheet_listsStopsNewestFirst() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    uiStateFlow.value = TrackingState(
      stops = listOf(stop(id = uuid(1), name = "動物園", minutesFromStart = 0), stop(id = uuid(2), name = "売店", minutesFromStart = 60)),
      currentStop = stop(id = Uuid.NIL, name = "カフェ", minutesFromStart = 120),
    )
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 立ち寄り中も数に入れ、新しい順（立ち寄り中 → 2 → 1）に並ぶ。
    composeTestRule.onNodeWithText("立ち寄り3件（新しい順）").assertIsDisplayed()
    // ハーフでは新しい 2 件ほどしか見えないので、広げて全部を出す。
    composeTestRule.onNode(
      SemanticsMatcher("シートを広げる") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "シートを広げる" },
    ).performClick()
    // 立ち寄り中の名前は上の段（● 立ち寄り中）にも出るので、一覧の中の行を指す。
    fun rowTop(name: String) = composeTestRule
      .onNode(hasText(name, substring = true) and hasAnyAncestor(hasTestTag("recordingStopList")))
      .fetchSemanticsNode().boundsInRoot.top
    val current = rowTop("カフェ")
    val second = rowTop("売店")
    val first = rowTop("動物園")
    assert(current < second && second < first) { "新しい順になっていない: $current, $second, $first" }
    composeTestRule.onNodeWithText("滞在中", substring = true).assertIsDisplayed()
  }

  @Test
  fun trackingScreen_recordSheet_staysHiddenWhenFirstStopArrives() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 畳んだあとに最初の立ち寄りが来て、シートの高さが変わっても、勝手に開かない。
    composeTestRule.onNodeWithContentDescription("シートを畳む").performClick()
    composeTestRule.waitForIdle()
    uiStateFlow.value = uiStateFlow.value.copy(stops = listOf(stop(id = uuid(1), name = "動物園", minutesFromStart = 0)))
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithContentDescription("記録停止").assertIsNotDisplayed()
    composeTestRule.onNodeWithText("▲ 記録中", substring = true).assertIsDisplayed()
  }

  @Test
  fun trackingScreen_recordSheet_saysNoStopsYet() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = true)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithText("まだ立ち寄りはありません").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_recordSheet_editsStopsLikeTrackDetail() {
    recordingFlow.value = RecordingControlState(
      hasLocationPermission = true,
      isTracking = true,
      currentLocation = LocationInfo(latitude = 35.0, longitude = 139.0, accuracy = 5f, timestamp = "10:00"),
      currentTrack = TrackView(
        id = uuid(1),
        startTime = Date(1_700_000_000_000L),
        endTime = null,
        isActive = true,
        createdAt = Date(0L),
        updatedAt = Date(0L),
      ),
    )
    uiStateFlow.value = TrackingState(
      stops = listOf(stop(id = uuid(1), name = "動物園", minutesFromStart = 0)),
      currentStop = stop(id = Uuid.NIL, name = "カフェ", minutesFromStart = 60),
    )
    unresolvedCountFlow.value = 2
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 未命名の経路は「名前を付ける」。押すと経路詳細と同じ名前のダイアログ。
    composeTestRule.onNodeWithText("名前を付ける").performClick()
    composeTestRule.onNodeWithText("経路の名前").assertIsDisplayed()
    composeTestRule.onNodeWithText("やめる").performClick()

    // 未取得の場所があれば「場所を取得」の帯。
    composeTestRule.onNodeWithText("場所を取得（未取得 2件）").performClick()
    verify { stopEdit.resolveNames() }

    // 立ち寄り中は「今ここ」を押せない（今いる立ち寄りは行の ⋮ から変える）。
    composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").assertIsNotEnabled()

    // 立ち寄り中の行（先頭）にも ⋮ が出る。中身は保存前でもできることだけで、削除の代わりに「立ち寄り中をやめる」。
    composeTestRule.onAllNodesWithContentDescription("操作").assertCountEquals(2)
    composeTestRule.onAllNodesWithContentDescription("操作")[0].performClick()
    composeTestRule.onNodeWithText("立ち寄り中をやめる").performClick()
    verify { stopEdit.dismissLiveStop() }

    // 確定した立ち寄りの行は経路詳細と同じ並び。記録画面では削除がすぐ入り、スナックバーの「取り消す」がつく。
    composeTestRule.onAllNodesWithContentDescription("操作")[1].performClick()
    composeTestRule.onNodeWithText("削除").performClick()
    verify { stopEdit.deleteStops(listOf(uuid(1))) }
    composeTestRule.onNodeWithText("取り消す").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_addHere_startsStopRightAway() {
    coEvery { placeEdit.nearbyPois(any(), any()) } returns emptyList()
    recordingFlow.value = RecordingControlState(
      hasLocationPermission = true,
      isTracking = true,
      currentLocation = LocationInfo(latitude = 35.0, longitude = 139.0, accuracy = 5f, timestamp = "10:00"),
    )
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    // 「今ここ」は区間を選ばず、その場で立ち寄り中にする（終わった立ち寄りは足さない）。
    composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").performClick()
    composeTestRule.onNodeWithText("今から立ち寄り中にします", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()
    // 近くに登録済みの場所が無く、何も選ばずに始めた → 新しい場所（名前は後で自動で付く）。
    verify { manualStop.startStopHere(35.0, 139.0, any(), StopPlaceChoice.New(null)) }
    verify(exactly = 0) { manualStop.addManualStopWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun trackingScreen_reassignStop_opensThePlacePickerSheet_andReassignsOnlyThatVisit() {
    coEvery { placeEdit.nearbyPois(any(), any()) } returns emptyList()
    recordingFlow.value = RecordingControlState(
      hasLocationPermission = true,
      isTracking = true,
      currentLocation = LocationInfo(latitude = 35.0, longitude = 139.0, accuracy = 5f, timestamp = "10:00"),
      currentTrack = TrackView(
        id = uuid(1),
        startTime = Date(1_700_000_000_000L),
        endTime = null,
        isActive = true,
        createdAt = Date(0L),
        updatedAt = Date(0L),
      ),
    )
    uiStateFlow.value = TrackingState(stops = listOf(stop(id = uuid(1), name = "動物園", minutesFromStart = 0)))
    setTrackingContent()

    // 確定した立ち寄りの ⋮ の「場所を選び直す」は、ダイアログではなく地図を見ながら選ぶシート（→ docs/specs/stops.md の「場所を選ぶシート」）。
    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("場所を選び直す").performClick()
    composeTestRule.onNodeWithText("地図の施設・場所をタップしても選べます", substring = true).assertIsDisplayed()
    // 記録のシートは下がる（場所を選ぶシートだけが出る）。
    composeTestRule.onNodeWithText("いまの場所").assertIsDisplayed()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText("この場所に直す").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("新しい場所の名前（任意）").performClick()
    composeTestRule.onNodeWithText("新しい場所の名前（任意）").performTextInput("売店")
    composeTestRule.onNodeWithText("この場所に直す").performClick()

    verify { manualStop.reassignStop(uuid(1), StopPlaceChoice.New("売店")) }
    composeTestRule.onNodeWithText("この場所に直す").assertDoesNotExist()
  }

  /** 記録中の経路の立ち寄り（[minutesFromStart] 分後に着いて 30 分いた）。 */
  private fun stop(id: Uuid, name: String, minutesFromStart: Int): StopView {
    val arrival = Date(1_700_000_000_000L + minutesFromStart * 60_000L)
    return StopView(
      id = id,
      place = PlaceView(
        id = uuid(id.n + 100),
        name = name,
        latitude = 35.0,
        longitude = 139.0,
        note = null,
        googleName = null,
        googleAddress = null,
        category = null,
        googlePlaceId = null,
        createdAt = Date(0L),
        updatedAt = Date(0L),
      ),
      trackId = uuid(1),
      arrivalTime = arrival,
      departureTime = Date(arrival.time + 30 * 60_000L),
    )
  }

  @Test
  fun trackingScreen_layers_containOnlyRegisteredPlaces() {
    setTrackingScreen()

    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").performClick()
    composeTestRule.onNodeWithTag("mapLayersPanel").assertIsDisplayed()
    composeTestRule.onNodeWithText("登録済みの場所").assertIsDisplayed()
    // 経路と計画を重ねるのは下のシートのタブ（レイヤーには置かない → adr/0057）。
    composeTestRule.onNodeWithText("この範囲の経路").assertDoesNotExist()
    composeTestRule.onNodeWithText("計画を重ねる").assertDoesNotExist()

    composeTestRule.onNodeWithText("登録済みの場所").performClick()
    verify { mapPlaces.toggleShow() }
  }

  @Test
  fun trackingScreen_sheetTabs_switchBetweenRecordTracksAndPlans() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    setTrackingScreen()

    // 停止中もタブを出す。はじめは記録のタブ。
    composeTestRule.onNodeWithTag(TAB_RECORD).assertIsSelected()
    composeTestRule.onNodeWithText("記録していません").assertIsDisplayed()

    // 履歴のタブ: この範囲の経路の一覧（探し直す）。
    composeTestRule.onNodeWithTag(TAB_TRACKS).performClick()
    composeTestRule.onNodeWithTag(TAB_TRACKS).assertIsSelected()
    composeTestRule.onNodeWithText("この範囲の経路", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("探し直す").assertIsDisplayed()
    composeTestRule.onNodeWithText("記録していません").assertDoesNotExist()

    // 畳むと戻すボタンは今のタブの要約。
    composeTestRule.onNodeWithContentDescription("シートを畳む").performClick()
    composeTestRule.onNodeWithText("▲ 履歴の経路").assertIsDisplayed().performClick()

    // 計画のタブ: 計画が無ければ作る案内。
    composeTestRule.onNodeWithTag(TAB_PLANS).performClick()
    composeTestRule.onNodeWithText("計画がありません", substring = true).assertIsDisplayed()

    // 記録のタブに戻る。
    composeTestRule.onNodeWithTag(TAB_RECORD).performClick()
    composeTestRule.onNodeWithText("記録していません").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_sheetTabs_keepHeightWhileSwitchingUntilShrunk() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    setTrackingScreen()
    fun tabsTop() = composeTestRule.onNodeWithTag(TAB_RECORD).getBoundsInRoot().top
    val stoppedTop = tabsTop()

    // 履歴のタブは高い。そこから停止中の記録のタブに戻っても、下がらない（タブの行が同じ位置に留まる）。
    composeTestRule.onNodeWithTag(TAB_TRACKS).performClick()
    composeTestRule.waitForIdle()
    val listTop = tabsTop()
    assert(listTop < stoppedTop) { "履歴のタブが高くなっていない: $listTop, $stoppedTop" }
    composeTestRule.onNodeWithTag(TAB_RECORD).performClick()
    composeTestRule.waitForIdle()
    assertEquals(listTop, tabsTop())

    // 上げている間の ▼ は、畳まずに本来の高さへ縮める。
    composeTestRule.onNodeWithContentDescription("シートを縮める").performClick()
    composeTestRule.waitForIdle()
    assertEquals(stoppedTop, tabsTop())
    composeTestRule.onNodeWithText("記録していません").assertIsDisplayed()

    // 下へ少し引いても、本来の高さへ縮める。
    composeTestRule.onNodeWithTag(TAB_PLANS).performClick()
    composeTestRule.onNodeWithTag(TAB_RECORD).performClick()
    composeTestRule.waitForIdle()
    assertEquals(listTop, tabsTop())
    composeTestRule.onNodeWithTag("sheetDragHandle").performTouchInput {
      swipeDown(startY = centerY, endY = centerY + 60.dp.toPx(), durationMillis = 300)
    }
    composeTestRule.waitForIdle()
    assertEquals(stoppedTop, tabsTop())

    // 上げていなければ、▼ は今までどおり畳む。
    composeTestRule.onNodeWithContentDescription("シートを畳む").performClick()
    composeTestRule.onNodeWithText("▲ 記録していません").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_sheetTabs_startingRecordingReturnsToRecordTab() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isTracking = false)
    setTrackingScreen()

    composeTestRule.onNodeWithTag(TAB_PLANS).performClick()
    recordingFlow.value = recordingFlow.value.copy(isTracking = true)
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(TAB_RECORD).assertIsSelected()
    composeTestRule.onNodeWithContentDescription("記録停止").assertIsDisplayed()
  }

  @Test
  fun trackingScreen_batteryBanner_opensSettings() {
    recordingFlow.value = RecordingControlState(hasLocationPermission = true, isIgnoringBatteryOptimizations = false)
    val onOpenSettings = mockk<() -> Unit>(relaxed = true)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          onOpenSettings = onOpenSettings,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithText("電池の最適化で記録が止まることがあります").performClick()
    verify { onOpenSettings() }
  }

  /** 計画を一覧に足す（中身は場所の行 1 つ）。 */
  private fun addPlan(id: Uuid, title: String, start: LocalDate?, days: Int = 1) {
    val plan = PlanView(id = id, title = title, note = null, startDate = start, dayCount = days, createdAt = Date(0), updatedAt = Date(0))
    val item = PlanItemView(
      id = uuid(id.n * 10),
      planId = id,
      dayIndex = 1,
      position = 0,
      place = PlanPlace(placeId = id, name = "場所$id", latitude = 35.0, longitude = 139.0),
      title = null,
      note = null,
      plannedTime = null,
      stayMinutes = null,
    )
    planDetails[id] = PlanDetail(plan, listOf(item))
    plansFlow.value = plansFlow.value + PlanSummary(plan, placeCount = 1)
  }

  private fun setTrackingScreen() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackingScreen(
          onRequestPermission = mockOnRequestPermission,
          viewModel = mockViewModel,
          trackOverlayViewModel = overlayViewModel,
          planLinkPromptViewModel = planLinkPromptViewModel,
          planCompletePromptViewModel = planCompletePromptViewModel,
          planOverlayViewModel = planOverlayViewModel,
          mapContent = {},
        )
      }
    }
  }

  /** レイヤーのボタンの状態（「表示中」「なし」）。 */
  private fun layersButtonState(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)

  @Test
  fun trackingScreen_planTab_todaysPlanIsShownAndStaysOffAfterHiding() {
    addPlan(uuid(1), "鎌倉散歩", LocalDate.now())
    setTrackingScreen()

    composeTestRule.waitUntil(5_000) { planOverlayViewModel.uiState.value.shownCount > 0 }
    // 重ねている数はタブに添える。
    composeTestRule.onNodeWithText("計画 1").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithText("今日・結び付き").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(1)}").assertIsOn()
    composeTestRule.onNodeWithText("今日 ・ 日帰り").assertIsDisplayed()

    // 外しても行は残り、自動で戻らない（計画の一覧が流れ直しても）。下の区分に二度は出さない。
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(1)}").performClick()
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(1)}").assertIsOff()
    plansFlow.value = plansFlow.value.toList()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(1)}").assertIsOff()
    composeTestRule.onNodeWithTag(TAB_PLANS).assert(hasText("計画"))
    composeTestRule.onNodeWithText("計画 1").assertDoesNotExist()
  }

  @Test
  fun trackingScreen_planTab_chooseAnotherPlanInTheSheet() {
    addPlan(uuid(2), "いつか鎌倉", null)
    addPlan(uuid(3), "紅葉の高尾山", LocalDate.now().plusDays(7))
    setTrackingScreen()

    composeTestRule.waitUntil(5_000) { planOverlayViewModel.uiState.value.choices.isNotEmpty() }
    composeTestRule.onNodeWithTag(TAB_PLANS).performClick()
    // 今日の計画が無ければ、先頭の区分は出さない。ほかの計画は一覧と同じ区分で出す。
    composeTestRule.onNodeWithText("今日・結び付き").assertDoesNotExist()
    composeTestRule.onNodeWithText("これから").assertIsDisplayed()
    composeTestRule.onNodeWithText("日付なし").assertIsDisplayed()
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(2)}").assertIsOff().performClick()
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(2)}").assertIsOn()
    composeTestRule.onNodeWithTag("planOverlayChoice:${uuid(3)}").assertIsOff()

    // 手で重ねた数がタブに出る。レイヤーは塗らない（登録済みの場所だけ）。
    composeTestRule.onNodeWithText("計画 1").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").assert(layersButtonState("なし"))
  }
}

/** 下のシートのタブ。 */
private const val TAB_RECORD = "trackingSheetTab_RECORD"
private const val TAB_TRACKS = "trackingSheetTab_TRACKS"
private const val TAB_PLANS = "trackingSheetTab_PLANS"

/** 記録画面の上の検索の入口（施設と地域の共通の窓を開く）。 */
private const val SEARCH_ENTRY = "場所・地域を検索"

/** 検索窓の候補の「地域へ移動」の行。 */
private const val MOVE_ROW = "mapSearchCandidate_MoveToRegion"

/** 検索窓の候補の「登録」「場所として登録」の行。 */
private const val REGISTER_ROW = "mapSearchCandidate_Register"

/** 検索窓の下の切り替えの「場所」。 */
private const val MODE_PLACE = "mapSearchMode_Place"

/** 検索窓の下の切り替えの「地域」。 */
private const val MODE_REGION = "mapSearchMode_Region"
