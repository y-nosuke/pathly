package com.pathly.presentation.places

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.presentation.common.rememberFloatingSheetState
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 登録済みの施設を選んだときの登録のシート（→ docs/specs/places.md の「登録済みの施設は登録できない」）。 */
@RunWith(AndroidJUnit4::class)
class PlaceRegisterAlreadyRegisteredTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val searchResult = PlaceSearchResult("g-cafe", "喫茶店", "東京都千代田区", null, 35.68, 139.76)

  private val fromPlan = PlaceRegisterOptions(
    initialWishlist = true,
    registerLabel = "登録して 2日目に足す",
    addExistingLabel = "2日目に足す",
  )

  private fun setSheet(
    target: PlaceSheetTarget,
    registered: Map<String, SameFacilityPlace>,
    onRegisterNew: () -> Unit = {},
    options: PlaceRegisterOptions? = null,
  ) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        val state = rememberFloatingSheetState(peekFraction = 0.9f)
        Box(modifier = Modifier.fillMaxSize()) {
          PlaceActionSheet(
            target = target,
            onDismiss = {},
            onFetchPoiDetails = { null },
            onFindRegistered = { registered[it] },
            onRegisterNew = { _, _, _, _, _, _, _, _, _ -> onRegisterNew() },
            sheetState = state,
            registerOptions = options,
            modifier = Modifier.align(Alignment.BottomCenter),
          )
        }
      }
    }
  }

  @Test
  fun fromPlan_registeredFacility_addsExistingWithoutNotice() {
    var registers = 0
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf("g-cafe" to SameFacilityPlace(placeId = 7, name = "いつもの喫茶店")),
      onRegisterNew = { registers++ },
      options = fromPlan,
    )

    composeTestRule.onNodeWithTag("placeAlreadyRegistered").assertDoesNotExist()
    composeTestRule.onNodeWithText("登録して 2日目に足す").assertDoesNotExist()
    composeTestRule.onNodeWithText("2日目に足す").assertIsEnabled().performClick()
    assertEquals(1, registers)
  }

  @Test
  fun fromPlan_unregisteredFacility_registersAndAdds() {
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = emptyMap(),
      options = fromPlan,
    )

    composeTestRule.onNodeWithText("登録して 2日目に足す").assertIsEnabled()
  }

  @Test
  fun registeredFacility_registerDisabled_andTellsWhy() {
    var registers = 0
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf("g-cafe" to SameFacilityPlace(placeId = 7, name = "いつもの喫茶店")),
      onRegisterNew = { registers++ },
    )

    composeTestRule.onNodeWithTag("placeRegister").assertIsNotEnabled()
    composeTestRule.onNodeWithText("この場所は「いつもの喫茶店」として登録済みです").assertExists()
    composeTestRule.onNodeWithTag("placeRegister").performClick()
    assertEquals(0, registers)
  }

  @Test
  fun registeredFacilityWithoutName_tellsWithoutName() {
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf("g-cafe" to SameFacilityPlace(placeId = 7, name = null)),
    )

    composeTestRule.onNodeWithTag("placeRegister").assertIsNotEnabled()
    composeTestRule.onNodeWithText("この場所は登録済みです").assertExists()
  }

  @Test
  fun unregisteredFacility_canRegister() {
    var registers = 0
    setSheet(
      target = PlaceSheetTarget.NewSearchResult(searchResult),
      registered = mapOf("g-other" to SameFacilityPlace(placeId = 7, name = "別の店")),
      onRegisterNew = { registers++ },
    )

    composeTestRule.onNodeWithTag("placeAlreadyRegistered").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeRegister").assertIsEnabled().performClick()
    assertEquals(1, registers)
  }

  @Test
  fun emptyPoint_canRegister_withoutLookup() {
    var lookups = 0
    composeTestRule.setContent {
      PathlyAndroidTheme {
        val state = rememberFloatingSheetState(peekFraction = 0.9f)
        Box(modifier = Modifier.fillMaxSize()) {
          PlaceActionSheet(
            target = PlaceSheetTarget.NewPoint(LatLng(35.68, 139.76)),
            onDismiss = {},
            onFetchPoiDetails = { null },
            onFindRegistered = {
              lookups++
              null
            },
            onRegisterNew = { _, _, _, _, _, _, _, _, _ -> },
            sheetState = state,
            modifier = Modifier.align(Alignment.BottomCenter),
          )
        }
      }
    }

    composeTestRule.onNodeWithTag("placeRegister").assertIsEnabled()
    assertEquals(0, lookups)
  }
}
