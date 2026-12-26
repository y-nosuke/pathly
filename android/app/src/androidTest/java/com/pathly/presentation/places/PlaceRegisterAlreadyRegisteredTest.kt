package com.pathly.presentation.places

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.PointOfInterest
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.toPickedFacility
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.presentation.common.rememberFloatingSheetState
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

/** 登録済みの施設を選んだときの場所のシート（→ docs/specs/places.md の「登録済みの施設を選んだらその場所を開く」）。 */
@RunWith(AndroidJUnit4::class)
class PlaceRegisterAlreadyRegisteredTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val searchResult = PlaceSearchResult("g-cafe", "喫茶店", "東京都千代田区", null, 35.68, 139.76)

  private val cafe = searchResult.toPickedFacility()

  // 地図のアイコンの ID は、検索の結果の ID とは別のもの（→ adr/0083）。
  private val cafeIcon = PickedFacility.OnMap("poi-cafe", "喫茶店")
  private val cafePoi = PlaceSheetTarget.NewPoi(PointOfInterest(LatLng(35.68, 139.76), "poi-cafe", "喫茶店"))

  private val fromPlan = PlaceRegisterOptions(
    initialWishlist = true,
    registerLabel = "登録して 2日目に足す",
    addExistingLabel = "2日目に足す",
  )

  private var registers = 0
  private var savedNote: String? = null
  private var lookups = 0

  private var target by mutableStateOf<PlaceSheetTarget?>(null)

  private fun setSheet(
    target: PlaceSheetTarget,
    registered: Map<PickedFacility, SameFacilityPlace>,
    options: PlaceRegisterOptions? = null,
  ) {
    this.target = target
    val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
      override suspend fun registeredPlaceFor(facility: PickedFacility): SameFacilityPlace? {
        lookups++
        return registered[facility]
      }
      override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = flowOf(item(placeId))
      override fun savePlaceEdits(item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) {
        savedNote = edits.note
        onDone(PlaceSaveOutcome.Saved)
      }
    }
    composeTestRule.setContent {
      PathlyAndroidTheme {
        val state = rememberFloatingSheetState(peekFraction = 0.9f)
        Box(modifier = Modifier.fillMaxSize()) {
          PlaceActionSheet(
            target = checkNotNull(this@PlaceRegisterAlreadyRegisteredTest.target),
            onDismiss = {},
            placeEdit = placeEdit,
            onOpenTrack = {},
            onOpenPlan = { _, _ -> },
            onBeforeOpenOther = {},
            onAddStop = null,
            unsaved = rememberPlaceUnsavedChanges(),
            closeNow = {},
            onRegisterNew = { _, _, _, _, _, _, _, _ -> registers++ },
            sheetState = state,
            registerOptions = options,
            modifier = Modifier.align(Alignment.BottomCenter),
          )
        }
      }
    }
  }

  @Test
  fun registeredFacility_opensExistingPlace_saveEnabledAfterEditing() {
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf(cafe to SameFacilityPlace(placeId = uuid(7), name = "いつもの喫茶店")),
    )

    // 登録のシートではなく、その場所の編集（保存は直すまで押せない）。
    composeTestRule.onNodeWithTag("placeRegister").assertDoesNotExist()
    composeTestRule.onNodeWithText("いつもの喫茶店").assertIsDisplayed()
    composeTestRule.onNodeWithTag("placeRegisteredChip", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag("placeSave").assertIsNotEnabled()

    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")
    composeTestRule.onNodeWithTag("placeSave").assertIsEnabled().performClick()

    assertEquals("窓際の席", savedNote)
    assertEquals(0, registers)
  }

  @Test
  fun registeredPoi_opensExistingPlace() {
    setSheet(
      target = cafePoi,
      registered = mapOf(cafeIcon to SameFacilityPlace(placeId = uuid(7), name = "いつもの喫茶店")),
    )

    composeTestRule.onNodeWithTag("placeRegister").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeSave").assertIsNotEnabled()
  }

  @Test
  fun emptyPoint_afterRegisteredPoi_showsTheRegisterSheet_notThePreviousPlace() {
    // 場所のシートを開いたまま、地図の別のところを押した。
    setSheet(target = cafePoi, registered = mapOf(cafeIcon to SameFacilityPlace(placeId = uuid(7), name = "いつもの喫茶店")))
    composeTestRule.onNodeWithText("いつもの喫茶店").assertIsDisplayed()

    composeTestRule.runOnIdle { this.target = PlaceSheetTarget.NewPoint(LatLng(35.69, 139.77)) }

    composeTestRule.onNodeWithText("いつもの喫茶店").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeRegister").assertIsEnabled()
    composeTestRule.onNodeWithTag("placeUnregisteredChip", useUnmergedTree = true).assertIsDisplayed()
  }

  @Test
  fun unregisteredFacility_canRegister() {
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf(PickedFacility.Confirmed("g-other", "別の店") to SameFacilityPlace(placeId = uuid(7), name = "別の店")),
    )

    composeTestRule.onNodeWithTag("placeUnregisteredChip", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag("placeRegister").assertIsEnabled().performClick()
    assertEquals(1, registers)
  }

  @Test
  fun emptyPoint_canRegister_withoutLookup() {
    setSheet(target = PlaceSheetTarget.NewPoint(LatLng(35.68, 139.76)), registered = emptyMap())

    composeTestRule.onNodeWithTag("placeRegister").assertIsEnabled()
    composeTestRule.onNodeWithTag("placeUnregisteredChip", useUnmergedTree = true).assertIsDisplayed()
    assertEquals(0, lookups)
  }

  @Test
  fun fromPlan_registeredFacility_addsExisting() {
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf(cafe to SameFacilityPlace(placeId = uuid(7), name = "いつもの喫茶店")),
      options = fromPlan,
    )

    composeTestRule.onNodeWithText("登録して 2日目に足す").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeRegisteredChip", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("2日目に足す").assertIsEnabled().performClick()
    assertEquals(1, registers)
  }

  @Test
  fun fromPlan_unregisteredFacility_registersAndAdds() {
    setSheet(target = PlaceSheetTarget.NewSearchResult(searchResult), registered = emptyMap(), options = fromPlan)

    composeTestRule.onNodeWithText("登録して 2日目に足す").assertIsEnabled()
    composeTestRule.onNodeWithTag("placeUnregisteredChip", useUnmergedTree = true).assertIsDisplayed()
  }

  private fun item(id: Uuid) = PlaceListItem(
    place = PlaceView(
      id = id,
      name = "いつもの喫茶店",
      latitude = 35.68,
      longitude = 139.76,
      note = null,
      googleName = "喫茶店",
      googleAddress = null,
      category = null,
      googlePlaceId = "g-cafe",
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
