package com.pathly.presentation.places

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.LatLng
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の編集で、保存していない変更があるまま閉じると聞く（→ docs/specs/places.md の「編集して保存する」）。
 * 場所詳細（戻る）と、地図のマーカーから開くシート（閉じる・戻る・入れ替わり・立ち寄りに追加）、登録のシート（入力したまま閉じる）を確かめる。
 */
@RunWith(AndroidJUnit4::class)
class PlaceUnsavedChangesTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val existing = PlaceSheetTarget.Existing(placeId = uuid(1))
  private val newPoint = PlaceSheetTarget.NewPoint(LatLng(35.33, 139.56))

  private var savedNote: String? = null
  private var registeredMemo: String? = null

  // ---- 場所詳細 ----

  @Test
  fun `場所詳細は変更が無ければ聞かずに戻る`() {
    var backed = false
    setDetail(onBack = { backed = true })

    composeTestRule.onNodeWithContentDescription("戻る").performClick()

    assertTrue(backed)
    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
  }

  @Test
  fun `場所詳細で直してから戻ると聞き編集を続けると留まり破棄で保存せずに戻る`() {
    var backed = false
    setDetail(onBack = { backed = true })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithText("保存していない変更があります").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unsavedKeepEditing").performClick()
    assertFalse(backed)
    composeTestRule.onNodeWithText("窓際の席").assertIsDisplayed()

    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()
    assertTrue(backed)
    assertNull(savedNote)
  }

  @Test
  fun `場所詳細で直してから戻ると聞き保存で保存してから戻る`() {
    var backed = false
    setDetail(onBack = { backed = true })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedSave").performClick()

    assertEquals("窓際の席", savedNote)
    assertTrue(backed)
  }

  // 場所詳細で地図を押して別のシートが出ると本文は引っ込むが、直した中身は [PlaceEditorState] に残る。
  @Test
  fun `本文が引っ込んで戻っても直した中身は残る`() {
    var shownBody by mutableStateOf(true)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        val state = rememberPlaceEditorState(uuid(1))
        Column(modifier = Modifier.fillMaxSize()) {
          if (shownBody) {
            PlaceEditorBody(
              item = item(),
              visits = emptyList(),
              onSave = { _, onDone -> onDone(PlaceSaveOutcome.Saved) },
              onDelete = {},
              onOpenTrack = {},
              onOpenPlan = { _, _ -> },
              onFetchNearbyPois = { _, _ -> emptyList() },
              onSearchPredictions = { emptyList() },
              onFetchPrediction = { null },
              mergeActions = null,
              state = state,
              showHeader = false,
            )
          }
        }
      }
    }
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.runOnIdle { shownBody = false }
    composeTestRule.onNodeWithText("窓際の席").assertDoesNotExist()
    composeTestRule.runOnIdle { shownBody = true }

    composeTestRule.onNodeWithText("窓際の席").assertIsDisplayed()
  }

  // ---- 地図のマーカーから開くシート ----

  @Test
  fun `シートで直してからシステムの戻るを押すと聞き破棄で閉じる`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    setHost(target = { target }, setTarget = { target = it })
    // キーボードを出すと、閉じ切る前の「戻る」をキーボードが受けてしまうので、フォーカスせずに入れる。
    composeTestRule.onNodeWithText("メモ（任意）").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("窓際の席")) }

    Espresso.pressBack()
    composeTestRule.onNodeWithText("保存していない変更があります").assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals(existing, target) }
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()

    composeTestRule.runOnIdle { assertNull(target) }
    assertNull(savedNote)
  }

  @Test
  fun `同じ場所のまま対象だけが変わっても聞かない`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.runOnIdle { target = PlaceSheetTarget.Existing(placeId = uuid(1), openLinkPicker = true) }

    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
    composeTestRule.onNodeWithText("窓際の席").assertIsDisplayed()
  }

  @Test
  fun `シートは変更が無ければほかの地点を押しても聞かずに入れ替わる`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").assertIsDisplayed()

    composeTestRule.runOnIdle { target = newPoint }

    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
    composeTestRule.onNodeWithText("この地点を場所として登録").assertIsDisplayed()
  }

  @Test
  fun `シートで直してからほかの地点を押すと聞き編集を続けると元のシートに戻る`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.runOnIdle { target = newPoint }
    composeTestRule.onNodeWithText("保存していない変更があります").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unsavedKeepEditing").performClick()

    // 呼び出し側の対象も元に戻り、直した中身は残る。
    composeTestRule.runOnIdle { assertEquals(existing, target) }
    composeTestRule.onNodeWithText("窓際の席").assertIsDisplayed()
    composeTestRule.onNodeWithText("この地点を場所として登録").assertDoesNotExist()
  }

  @Test
  fun `シートで直してからほかの地点を押し破棄すると保存せずに入れ替わる`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.runOnIdle { target = newPoint }
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()

    composeTestRule.onNodeWithText("この地点を場所として登録").assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals(newPoint, target) }
    assertNull(savedNote)
  }

  @Test
  fun `シートで直してから閉じると聞き保存で保存してから閉じる`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.onNodeWithText("閉じる").performClick()
    composeTestRule.onNodeWithText("保存していない変更があります").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unsavedSave").performClick()

    assertEquals("窓際の席", savedNote)
    composeTestRule.runOnIdle { assertNull(target) }
    composeTestRule.onNodeWithText("メモ（任意）").assertDoesNotExist()
    // 閉じる操作の中でもう一度聞かない。
    composeTestRule.onNodeWithText("保存していない変更があります").assertDoesNotExist()
  }

  @Test
  fun `シートで直してから立ち寄りに足すと聞き破棄で捨ててから追加する`() {
    var target: PlaceSheetTarget? by mutableStateOf(existing)
    var added: PlaceListItem? = null
    setHost(target = { target }, setTarget = { target = it }, onAddStop = { added = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.onNodeWithText("立ち寄りに足す").performClick()
    assertNull(added)
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()

    assertEquals(uuid(1), added?.place?.id)
    assertNull(savedNote)
    composeTestRule.runOnIdle { assertNull(target) }
  }

  // ---- 登録のシート ----

  @Test
  fun `登録のシートは入力が無ければ聞かずに閉じる`() {
    var target: PlaceSheetTarget? by mutableStateOf(newPoint)
    setHost(target = { target }, setTarget = { target = it })

    composeTestRule.onNodeWithText("やめる").performClick()

    composeTestRule.onNodeWithText("登録していない入力があります").assertDoesNotExist()
    composeTestRule.runOnIdle { assertNull(target) }
  }

  @Test
  fun `登録のシートで入力してからやめると聞き登録で登録してから閉じる`() {
    var target: PlaceSheetTarget? by mutableStateOf(newPoint)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.onNodeWithText("やめる").performClick()
    composeTestRule.onNodeWithText("登録していない入力があります").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unsavedSave").assertTextEquals("登録")
    composeTestRule.onNodeWithTag("unsavedSave").performClick()

    assertEquals("窓際の席", registeredMemo)
    composeTestRule.runOnIdle { assertNull(target) }
    composeTestRule.onNodeWithText("登録していない入力があります").assertDoesNotExist()
  }

  @Test
  fun `登録のシートで入力してからほかの地点を押すと聞き編集を続けると元のシートに戻る`() {
    var target: PlaceSheetTarget? by mutableStateOf(newPoint)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.runOnIdle { target = existing }
    composeTestRule.onNodeWithText("登録していない入力があります").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unsavedKeepEditing").performClick()

    composeTestRule.runOnIdle { assertEquals(newPoint, target) }
    composeTestRule.onNodeWithText("窓際の席").assertIsDisplayed()
    assertNull(registeredMemo)
  }

  @Test
  fun `登録のシートで登録を押したら聞かずに閉じる`() {
    var target: PlaceSheetTarget? by mutableStateOf(newPoint)
    setHost(target = { target }, setTarget = { target = it })
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")

    composeTestRule.onNodeWithTag("placeRegister").performClick()

    assertEquals("窓際の席", registeredMemo)
    composeTestRule.runOnIdle { assertNull(target) }
    composeTestRule.onNodeWithText("登録していない入力があります").assertDoesNotExist()
  }

  private fun placeEdit() = object : PlaceEditUi by PlaceEditUi.None {
    override fun registerPlaceWithNearbyCheck(
      latitude: Double,
      longitude: Double,
      name: String?,
      wishlist: Boolean,
      priority: Priority,
      visited: Boolean,
      memo: String?,
      facility: PickedFacility?,
      knownDetails: PlaceSearchResult?,
      mainPlaceId: Uuid?,
    ) {
      registeredMemo = memo
    }

    override fun observePlace(placeId: Uuid): Flow<PlaceListItem?> = flowOf(item())

    override fun savePlaceEdits(item: PlaceListItem, edits: PlaceEdits, onDone: (PlaceSaveOutcome) -> Unit) {
      savedNote = edits.note
      onDone(PlaceSaveOutcome.Saved)
    }
  }

  private fun setDetail(onBack: () -> Unit) {
    val placeEdit = placeEdit()
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlaceDetailContent(
          item = item(),
          lists = PlaceEditorLists(),
          onBack = onBack,
          onOpenTrack = {},
          onOpenPlan = { _, _ -> },
          onDeleteRequest = {},
          placeEdit = placeEdit,
          registeredPlaces = MapRegisteredPlaces(places = emptyList(), shown = false, onToggle = {}, filter = MapPlaceFilter(), onFilterChange = {}),
          mapContent = {},
        )
      }
    }
  }

  // 呼び出し側（記録画面・経路詳細・場所詳細）と同じく、対象を状態に持ち、閉じる・元に戻すをそこへ書く。
  private fun setHost(
    target: () -> PlaceSheetTarget?,
    setTarget: (PlaceSheetTarget?) -> Unit,
    onAddStop: ((PlaceListItem) -> Unit)? = null,
  ) {
    val placeEdit = placeEdit()
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          PlaceEditHost(
            placeEdit = placeEdit,
            target = target(),
            onDismiss = { setTarget(null) },
            onOpenTrack = {},
            onOpenPlan = { _, _ -> },
            onRestoreTarget = setTarget,
            onAddStop = onAddStop,
            mainPlaceId = null,
            registerOptions = null,
            snackbarHostState = null,
            modifier = Modifier.align(Alignment.BottomCenter),
          )
        }
      }
    }
  }

  private fun item() = PlaceListItem(
    place = PlaceView(
      id = uuid(1),
      name = null,
      latitude = 35.32,
      longitude = 139.55,
      note = null,
      googleName = "喫茶ひなた",
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = null,
    priority = null,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
