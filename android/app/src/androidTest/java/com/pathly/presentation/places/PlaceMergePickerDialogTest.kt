package com.pathly.presentation.places

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlaceWithDistance
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/** 「ほかの場所とまとめる」（→ docs/specs/places.md の「手で場所をまとめる」）。 */
@RunWith(AndroidJUnit4::class)
class PlaceMergePickerDialogTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val withFacility = candidate(placeId = uuid(2), name = "道の駅みなと", distance = 42.0, hasGoogleInfo = true)
  private val withoutFacility = candidate(placeId = uuid(3), name = "無名の場所", distance = 5.0, hasGoogleInfo = false)

  private fun setDialog(item: PlaceListItem, onMerge: (SameFacilityPlace) -> Unit = {}) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlaceMergePickerDialog(
          item = item,
          onFindCandidates = { listOf(withoutFacility, withFacility) },
          onMerge = onMerge,
          onDismiss = {},
        )
      }
    }
  }

  @Test
  fun opened_showsThisPlaceGoesAwayAndNothingChosenYet() {
    setDialog(item(googlePlaceId = null))

    composeTestRule.onNodeWithText("駐車場").assertIsDisplayed()
    composeTestRule.onNodeWithText("✕ 消える").assertIsDisplayed()
    composeTestRule.onNodeWithText("下から選ぶ").assertIsDisplayed()
    composeTestRule.onNodeWithText("✓ 残る").assertIsDisplayed()
    composeTestRule.onNodeWithText("まとめる").assertIsNotEnabled()
  }

  @Test
  fun choosingCandidate_showsItAsKeptWithoutMerging() {
    var merged: SameFacilityPlace? = null
    setDialog(item(googlePlaceId = null), onMerge = { merged = it })

    composeTestRule.onNodeWithText("道の駅みなと").performClick()

    assertNull(merged)
    composeTestRule.onNodeWithText("下から選ぶ").assertDoesNotExist()
    // 図の右（残る方）と候補の行の 2 か所に出る。
    composeTestRule.onAllNodesWithText("道の駅みなと").assertCountEquals(2)
    composeTestRule.onNodeWithText("まとめる").assertIsEnabled()
  }

  @Test
  fun mergeButton_mergesIntoChosenCandidate() {
    var merged: SameFacilityPlace? = null
    setDialog(item(googlePlaceId = null), onMerge = { merged = it })

    composeTestRule.onNodeWithText("無名の場所").performClick()
    // 選び直せる。
    composeTestRule.onNodeWithText("道の駅みなと").performClick()
    composeTestRule.onNodeWithText("まとめる").performClick()

    assertEquals(SameFacilityPlace(uuid(2), "道の駅みなと"), merged)
    composeTestRule.onNodeWithText("まとめますか", substring = true).assertDoesNotExist()
  }

  @Test
  fun mergeButton_tappedTwice_mergesOnce() {
    var count = 0
    setDialog(item(googlePlaceId = null), onMerge = { count++ })

    composeTestRule.onNodeWithText("道の駅みなと").performClick()
    composeTestRule.onNodeWithText("まとめる").performClick()
    composeTestRule.onNodeWithText("まとめる").assertIsNotEnabled()

    assertEquals(1, count)
  }

  @Test
  fun noCandidates_noDiagramAndOnlyCancel() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlaceMergePickerDialog(
          item = item(googlePlaceId = null),
          onFindCandidates = { emptyList() },
          onMerge = {},
          onDismiss = {},
        )
      }
    }

    composeTestRule.onNodeWithText("近くにほかの場所はありません").assertIsDisplayed()
    composeTestRule.onNodeWithText("✕ 消える").assertDoesNotExist()
    composeTestRule.onNodeWithText("まとめる").assertDoesNotExist()
    composeTestRule.onNodeWithText("やめる").assertIsDisplayed()
  }

  @Test
  fun bothHaveFacility_noteOnlyOnThatCandidateRow() {
    setDialog(item(googlePlaceId = "g-1"))

    composeTestRule.onNodeWithText("「駐車場」の施設情報（パーキング港）は外れます").assertIsDisplayed()
    // 施設情報の無い候補には出さない（1 件だけ）。
    composeTestRule.onNodeWithText("外れます", substring = true).assertIsDisplayed()
  }

  @Test
  fun facilityNameSameAsDisplayName_isNotRepeated() {
    // 自分で名前を付けていなければ、表示名が施設名になる。
    setDialog(item(googlePlaceId = "g-1", name = null))

    composeTestRule.onNodeWithText("「パーキング港」の施設情報は外れます").assertIsDisplayed()
  }

  @Test
  fun thisPlaceHasNoFacility_noNote() {
    setDialog(item(googlePlaceId = null))

    composeTestRule.onNodeWithText("道の駅みなと").assertIsDisplayed()
    composeTestRule.onNodeWithText("外れます", substring = true).assertDoesNotExist()
  }

  private fun candidate(placeId: Uuid, name: String, distance: Double, hasGoogleInfo: Boolean) = PlaceWithDistance(
    place = RegisteredPlace(
      placeId = placeId,
      name = name,
      latitude = 35.0,
      longitude = 139.0,
      hasGoogleInfo = hasGoogleInfo,
    ),
    distanceMeters = distance,
  )

  private fun item(googlePlaceId: String?, name: String? = "駐車場") = PlaceListItem(
    place = PlaceView(
      id = uuid(1),
      name = name,
      latitude = 35.0,
      longitude = 139.0,
      note = null,
      googleName = if (googlePlaceId != null) "パーキング港" else null,
      googleAddress = null,
      category = null,
      googlePlaceId = googlePlaceId,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
