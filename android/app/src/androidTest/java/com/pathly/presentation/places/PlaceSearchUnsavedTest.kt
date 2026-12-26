package com.pathly.presentation.places

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.SameFacilityPlace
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

/** 「検索して登録」のシートを、変更や入力があるまま閉じようとすると聞く（→ docs/specs/places.md の「編集して保存する」）。 */
@RunWith(AndroidJUnit4::class)
class PlaceSearchUnsavedTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private var search by mutableStateOf(SearchState(result = PlaceSearchResult("gp-1", "喫茶ひなた", null, null, 35.32, 139.55)))
  private var registers = 0

  @Test
  fun `登録済みの施設を直したままシートを閉じると聞く`() = assertAsks(registered = true) { composeTestRule.onNodeWithText("閉じる").performClick() }

  @Test
  fun `登録済みの施設を直したまま候補に戻ると聞く`() = assertAsks(registered = true, leave = ::backToPredictions)

  @Test
  fun `登録済みの施設を直したままシステムの戻るを押すと聞く`() = assertAsks(registered = true, leave = Espresso::pressBack)

  @Test
  fun `未登録の施設に入力したままシートを閉じると聞く`() = assertAsks(registered = false) { composeTestRule.onNodeWithText("やめる").performClick() }

  @Test
  fun `未登録の施設に入力したまま候補に戻ると聞く`() = assertAsks(registered = false, leave = ::backToPredictions)

  @Test
  fun `未登録の施設に入力したままシステムの戻るを押すと聞く`() = assertAsks(registered = false, leave = Espresso::pressBack)

  @Test
  fun `何も変えていなければ聞かずに候補へ戻る`() {
    setSearch(registered = true)
    listOf(::backToPredictions, Espresso::pressBack, { composeTestRule.onNodeWithText("閉じる").performClick() }).forEach { leave ->
      val opened = search
      leave()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("unsavedDiscard").assertDoesNotExist()
      assertPredictionsShown()
      search = opened
      composeTestRule.waitForIdle()
    }
  }

  @Test
  fun `聞かれて登録を選ぶと、1 回だけ登録して閉じる`() {
    setSearch(registered = false)
    composeTestRule.onNodeWithText("行きたい").performScrollTo().performClick()
    backToPredictions()
    composeTestRule.onNode(hasText("登録") and hasAnyAncestor(isDialog())).performClick()
    composeTestRule.waitForIdle()

    assertEquals(1, registers)
    assertPredictionsShown()
  }

  /** 行きたいを変えて [leave] する → 聞く。［編集を続ける］なら変更が残り、［捨てる］なら候補へ戻る。 */
  private fun assertAsks(registered: Boolean, leave: () -> Unit) {
    val title = if (registered) "保存していない変更があります" else "登録していない入力があります"
    setSearch(registered)
    composeTestRule.onNodeWithText("行きたい").performScrollTo().performClick()

    leave()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText(title).assertIsDisplayed()
    composeTestRule.onNodeWithText("編集を続ける").performClick()
    composeTestRule.onNodeWithText("優先度").assertExists()
    composeTestRule.onNodeWithTag(if (registered) "placeSave" else "placeRegister").assertIsEnabled()

    leave()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()
    composeTestRule.waitForIdle()
    assertPredictionsShown()
    assertEquals(0, registers)
  }

  private fun backToPredictions() {
    composeTestRule.onNodeWithContentDescription("候補に戻る").performClick()
  }

  private fun assertPredictionsShown() {
    composeTestRule.onNodeWithText("検索して登録").assertIsDisplayed()
  }

  private fun setSearch(registered: Boolean) {
    val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
      override suspend fun registeredPlaceFor(facility: PickedFacility) = if (registered) SameFacilityPlace(uuid(1), "喫茶ひなた") else null
      override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = flowOf(item(placeId))
    }
    composeTestRule.setContent {
      PathlyAndroidTheme {
        SearchAddContent(
          search = search,
          onQueryChange = {},
          onSelectPrediction = {},
          onBackToPredictions = { search = search.copy(result = null) },
          onCancel = {},
          onRegister = { _, _, _, _, _, _, _, _ -> registers++ },
          placeEdit = placeEdit,
          onOpenTrack = {},
          onOpenPlan = { _, _ -> },
          registeredPlaces = emptyList(),
          mapContent = {},
        )
      }
    }
    composeTestRule.waitForIdle()
  }

  private fun item(id: Uuid) = PlaceListItem(
    place = PlaceView(id, "喫茶ひなた", 35.32, 139.55, null, null, null, null, null, Date(0), Date(0)),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
