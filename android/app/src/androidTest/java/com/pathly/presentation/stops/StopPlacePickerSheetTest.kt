package com.pathly.presentation.stops

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/**
 * 立ち寄りの場所を選ぶシート（→ docs/specs/stops.md の「場所を選ぶシート」・「今ここを立ち寄り」）。
 * 近くの登録済みの場所を既定で選ぶ・施設・新しい場所から 1 つ・地図のタップで選んだものがシートに出る・このエリアで探す、を見る。
 */
@RunWith(AndroidJUnit4::class)
class StopPlacePickerSheetTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val origin = Coordinate(35.0, 139.0)
  private val facility = PlaceSearchResult("gp-zoo", "テスト動物園", "東京都", null, 35.7, 139.7)
  private val nearbyShop = NearbyPlace(uuid(7), "スタバ 渋谷店", 35.0001, 139.0, distanceMeters = 12.0)
  private val nearbyUnnamed = NearbyPlace(uuid(8), null, 35.0002, 139.0, distanceMeters = 25.0)

  /** シートが引く登録済みの場所（開いたとき・このエリアで探す・施設の持ち主）。 */
  private fun source(nearby: List<NearbyPlace>, inArea: List<NearbyPlace> = emptyList()) = object : ManualStopUi by ManualStopUi.None {
    override suspend fun nearbyStopPlaces(origin: Coordinate) = nearby
    override suspend fun stopPlacesInArea(area: GeoBounds, center: Coordinate, origin: Coordinate) = inArea
  }

  private fun setSheet(
    nearby: List<NearbyPlace>,
    onConfirm: (StopPlaceChoice) -> Unit,
    purpose: StopPlacePickPurpose = StopPlacePickPurpose.StartHere,
    current: NearbyPlace? = null,
    state: StopPlacePickerState = StopPlacePickerState(origin),
    facilities: (Double, Double) -> List<PlaceSearchResult> = { _, _ -> listOf(facility) },
    inArea: List<NearbyPlace> = emptyList(),
  ): StopPlacePickerState {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        StopPlacePickerSheet(
          state = state,
          purpose = purpose,
          current = current,
          manualStop = source(nearby, inArea),
          onFetchFacilities = { lat, lng -> facilities(lat, lng) },
          onConfirm = { choice, _ -> onConfirm(choice) },
          onCancel = {},
          sheetState = rememberFloatingSheetState(peekFraction = 0.9f),
        )
      }
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000) { state.placesLoaded && state.facilities != null }
    return state
  }

  @Test
  fun here_nearbyPlaceIsChosenByDefault_andStartsThere() {
    var started: StopPlaceChoice? = null
    setSheet(listOf(nearbyShop, nearbyUnnamed), onConfirm = { started = it })

    composeTestRule.onNodeWithText("スタバ 渋谷店").assertIsDisplayed()
    composeTestRule.onNodeWithText("登録済み・12m").assertIsDisplayed()
    composeTestRule.onNodeWithText("名前の無い場所").assertIsDisplayed()
    composeTestRule.onNode(isSelectable() and hasText("スタバ 渋谷店")).assertIsSelected()

    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(StopPlaceChoice.Existing(uuid(7)), started)
  }

  @Test
  fun foldedSheet_showsRestoreButton_andComesBack() {
    setSheet(listOf(nearbyShop), onConfirm = {})

    // 地図を広く見るために畳める。畳んだら戻すボタンを出し、見えないシートが開いたまま残らないようにする。
    composeTestRule.onNodeWithContentDescription("シートを畳む").performClick()
    composeTestRule.onNodeWithText(MANUAL_STOP_RESTORE_LABEL).assertIsDisplayed().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText(MANUAL_STOP_RESTORE_LABEL).fetchSemanticsNodes().isEmpty()
    }
    composeTestRule.onNodeWithText("スタバ 渋谷店").assertIsDisplayed()
  }

  @Test
  fun here_newPlaceWithName_isNotJoinedToTheNearbyPlace() {
    var started: StopPlaceChoice? = null
    setSheet(listOf(nearbyShop), onConfirm = { started = it })

    // 名前欄にフォーカスした時点で「新しい場所」が選ばれる（打つ前に、既定の登録済みの場所から外れる）。
    composeTestRule.onNodeWithText("新しい場所の名前（任意）").performClick()
    composeTestRule.onNode(isSelectable() and hasText("新しい場所")).assertIsSelected()
    composeTestRule.onNode(isSelectable() and hasText("スタバ 渋谷店")).assertIsNotSelected()
    composeTestRule.onNodeWithText("新しい場所の名前（任意）").performTextInput("休憩所")
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(StopPlaceChoice.New("休憩所"), started)
  }

  @Test
  fun here_facilityCanBeChosenInsteadOfTheDefault() {
    var started: StopPlaceChoice? = null
    setSheet(listOf(nearbyShop), onConfirm = { started = it })

    composeTestRule.onNodeWithText("テスト動物園").performClick()
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(StopPlaceChoice.Facility("gp-zoo", "テスト動物園", 35.7, 139.7), started)
  }

  @Test
  fun here_withoutNearbyPlaces_nothingIsChosen_andStartsAsANewPlace() {
    var started: StopPlaceChoice? = null
    setSheet(emptyList(), onConfirm = { started = it })

    assertEquals(0, composeTestRule.onAllNodesWithText("登録済み", substring = true).fetchSemanticsNodes().size)
    composeTestRule.onNode(isSelectable() and hasText("新しい場所")).assertIsNotSelected()
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(StopPlaceChoice.New(null), started)
  }

  @Test
  fun reassignLiveStop_currentPlaceIsChosenByDefault() {
    var chosen: StopPlaceChoice? = null
    val current = NearbyPlace(uuid(9), "いまの店", 35.0, 139.0, distanceMeters = 0.0)
    setSheet(listOf(nearbyShop), onConfirm = { chosen = it }, purpose = StopPlacePickPurpose.ReassignLive(Date(1_000)), current = current)

    composeTestRule.onNodeWithText("場所を選び直す").assertIsDisplayed()
    composeTestRule.onNodeWithText("いまの場所").assertIsDisplayed()
    composeTestRule.onNode(isSelectable() and hasText("いまの店")).assertIsSelected()
    composeTestRule.onNodeWithText("この場所にする").performClick()

    assertEquals(StopPlaceChoice.Existing(uuid(9)), chosen)
  }

  @Test
  fun reassignStop_placeTappedOnTheMap_isChosenInTheSheet() {
    var chosen: StopPlaceChoice? = null
    val current = NearbyPlace(uuid(9), "いまの店", 35.0, 139.0, distanceMeters = 0.0)
    val state = setSheet(listOf(nearbyShop), onConfirm = { chosen = it }, purpose = StopPlacePickPurpose.ReassignStop, current = current)
    composeTestRule.onNodeWithText("この訪問だけを、正しい場所に付け替えます", substring = true).assertIsDisplayed()

    // 候補の一覧に出ない登録済みの場所を、地図のマーカーで選ぶ（画面が地図のタップを渡す）。
    composeTestRule.runOnIdle {
      state.pickOnMap(ManualStopTarget(35.009, 139.0, ManualStopOrigin.ExistingPlace(uuid(4), "遠くの店")))
    }
    composeTestRule.onNode(isSelectable() and hasText("遠くの店")).assertIsSelected()
    composeTestRule.onNodeWithText("登録済み・1.0km").assertIsDisplayed()
    composeTestRule.onNodeWithText("この場所に直す").performClick()

    assertEquals(StopPlaceChoice.Existing(uuid(4)), chosen)
  }

  @Test
  fun blankSpotTappedOnTheMap_becomesANewPlaceThere() {
    var chosen: StopPlaceChoice? = null
    val state = setSheet(listOf(nearbyShop), onConfirm = { chosen = it }, purpose = StopPlacePickPurpose.ReassignStop)

    composeTestRule.runOnIdle { state.pickOnMap(ManualStopTarget(35.001, 139.001, ManualStopOrigin.MapPoint)) }
    composeTestRule.onNodeWithText("地図で指した地点").assertIsDisplayed()
    composeTestRule.onNode(isSelectable() and hasText("新しい場所")).assertIsSelected()
    composeTestRule.onNodeWithText("この場所に直す").performClick()

    assertEquals(StopPlaceChoice.New(null, at = Coordinate(35.001, 139.001)), chosen)
  }

  @Test
  fun facilityHeldByANearbyPlace_isListedOnlyAsTheRegisteredPlace() {
    val luup = NearbyPlace(uuid(7), "LUUP", 35.0001, 139.0, distanceMeters = 12.0, googlePlaceId = "g-luup")
    val luupFacility = PlaceSearchResult("g-luup", "LUUP", null, null, 35.0001, 139.0)
    setSheet(listOf(luup), onConfirm = {}, facilities = { _, _ -> listOf(luupFacility, facility) })

    // 同じ施設が「登録済み」と「近くの施設」に 2 行並ばない。
    assertEquals(1, composeTestRule.onAllNodesWithText("LUUP").fetchSemanticsNodes().size)
    composeTestRule.onNodeWithText("テスト動物園").assertIsDisplayed()
  }

  @Test
  fun searchThisArea_replacesTheCandidatesWithThoseAroundTheMapCenter() {
    val far = NearbyPlace(uuid(6), "遠くの店", 35.009, 139.0, distanceMeters = 1000.0)
    val farFacility = PlaceSearchResult("g-far", "遠くの施設", null, null, 35.009, 139.0)
    val state = setSheet(
      listOf(nearbyShop),
      onConfirm = {},
      facilities = { lat, _ -> if (lat > 35.005) listOf(farFacility) else listOf(facility) },
      inArea = listOf(far),
    )

    composeTestRule.runOnIdle { state.searchArea(GeoBounds(35.008, 138.99, 35.011, 139.01), Coordinate(35.009, 139.0)) }
    composeTestRule.waitUntil(timeoutMillis = 5_000) { state.areaRequest == null && state.facilities != null }

    composeTestRule.onNodeWithText("遠くの店").assertIsDisplayed()
    composeTestRule.onNodeWithText("遠くの施設").assertIsDisplayed()
    // 前の範囲の施設は消える。選んでいた場所（既定の近くの店）は残る。
    assertEquals(0, composeTestRule.onAllNodesWithText("テスト動物園").fetchSemanticsNodes().size)
    composeTestRule.onNode(isSelectable() and hasText("スタバ 渋谷店")).assertIsSelected()
  }
}
