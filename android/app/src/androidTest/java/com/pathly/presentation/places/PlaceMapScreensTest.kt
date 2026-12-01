package com.pathly.presentation.places

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.model.MapPlaceFilter
import com.pathly.domain.model.Place
import com.pathly.domain.model.PlaceListItem
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceVisit
import com.pathly.domain.model.Priority
import com.pathly.domain.model.SameFacilityPlace
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/**
 * 場所詳細と地図で選んで追加の置き方（地図の画面の型 → docs/designs/ui-direction.md）。
 * 地図の中（マーカー・カメラ）は画面のテストでは見にくいので、地図は空スロットにして、上のバー・シート・メニューだけを確かめる。
 */
@RunWith(AndroidJUnit4::class)
class PlaceMapScreensTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `場所詳細は上のバーに名前と戻るがあり保存は直したときだけ下端に出る`() {
    var backed = false
    setDetail(item(visitCount = 0), visits = List(8) { visit(it.toLong()) }, onBack = { backed = true })

    composeTestRule.onNodeWithText("喫茶ひなた").assertIsDisplayed()
    // 変更が無いうちは保存の行をしまい、シートを中身に使う。
    composeTestRule.onNodeWithText("保存").assertDoesNotExist()
    // 直すと、訪問履歴が長くても下端に固定された保存が見える。
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")
    composeTestRule.onNodeWithText("保存").assertIsDisplayed().assertIsEnabled()

    // 保存していない変更があるので、戻ると聞く（→ PlaceUnsavedChangesTest）。破棄すれば戻る。
    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()
    assertTrue(backed)
  }

  @Test
  fun `メモを直すと保存が押せて保存で中身が渡る`() {
    var savedNote: String? = null
    setDetail(item(visitCount = 0), onSave = { savedNote = it })

    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")
    composeTestRule.onNodeWithText("保存").assertIsEnabled().performClick()

    assertEquals("窓際の席", savedNote)
  }

  @Test
  fun `保存が書けたら画面を離れる`() {
    var left = false
    setDetail(item(visitCount = 0), onSaved = { left = true })

    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("窓際の席")
    composeTestRule.onNodeWithTag("placeSave").performClick()

    assertTrue(left)
  }

  // 名前は経路と同じく見出しを押して付ける。ダイアログは［決める］で閉じ、ほかの欄と一緒に下端の［保存］で入る。
  @Test
  fun `見出しを押すと名前のダイアログが開き決めた名前は保存でほかの欄と一緒に入る`() {
    var saved: Pair<String, String>? = null
    setDetail(item(visitCount = 0), onSaveAll = { name, note -> saved = name to note })

    // シートの中に名前の欄は無い。
    composeTestRule.onNodeWithText("自分で付ける名前（任意）").assertDoesNotExist()
    composeTestRule.onNodeWithText("メモ（任意）").performTextInput("書きかけ")

    composeTestRule.onNodeWithText("喫茶ひなた").performClick()
    // 欄は空のまま、名札（ラベル）に Google の名前を出す（自分の名前が無いことが分かる）。
    composeTestRule.onNodeWithTag("placeNameField").assert(hasText("喫茶ひなた"))
    composeTestRule.onNodeWithText("空のときは Google の名前で表示します").assertIsDisplayed()
    // まだ何も入れていないうちは決められない。
    composeTestRule.onNode(hasText("決める") and hasAnyAncestor(isDialog())).assertIsNotEnabled()
    composeTestRule.onNodeWithText("Google の名前から書き換える").performClick()
    composeTestRule.onNodeWithTag("placeNameField").assert(hasText("喫茶ひなた")).performTextReplacement("ひなた")
    composeTestRule.onNode(hasText("決める") and hasAnyAncestor(isDialog())).performClick()

    // 決めただけではまだ入らない。見出しはすぐ決めた名前になる（メモの欄の入力でキーボードが出て見出しが画面の上へ
    // 押し出されていることがあるので、出ているかではなく、見出しにあるかを見る）。
    assertEquals(null, saved)
    composeTestRule.onNodeWithText("ひなた").assertExists()
    // 開き直すと、決めた名前が欄に入っている。
    composeTestRule.onNodeWithText("ひなた").performClick()
    composeTestRule.onNodeWithTag("placeNameField").assert(hasText("ひなた"))
    composeTestRule.onNodeWithText("やめる").performClick()

    composeTestRule.onNodeWithTag("placeSave").performClick()
    assertEquals("ひなた" to "書きかけ", saved)
  }

  @Test
  fun `名前だけを決めて保存せずに戻ると聞かれ捨てれば入らない`() {
    var saved: Pair<String, String>? = null
    var backed = false
    setDetail(item(visitCount = 0), onBack = { backed = true }, onSaveAll = { name, note -> saved = name to note })

    composeTestRule.onNodeWithText("喫茶ひなた").performClick()
    composeTestRule.onNodeWithTag("placeNameField").performTextReplacement("ひなた")
    composeTestRule.onNode(hasText("決める") and hasAnyAncestor(isDialog())).performClick()
    composeTestRule.onNodeWithTag("placeSave").assertIsDisplayed().assertIsEnabled()

    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()
    assertTrue(backed)
    assertEquals(null, saved)
  }

  @Test
  fun `しまうものは上のバーの⋮の中にあり削除はそこから`() {
    var deleted = false
    setDetail(item(visitCount = 0), onDelete = { deleted = true })

    // シートには出さない。
    composeTestRule.onNodeWithText("この場所を削除").assertDoesNotExist()
    composeTestRule.onNodeWithText("ほかの場所とまとめる").assertDoesNotExist()

    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithTag("mapOverflowMenu").assertIsDisplayed()
    composeTestRule.onNodeWithText("Google で情報を取得").assertIsDisplayed()
    composeTestRule.onNodeWithText("ほかの場所とまとめる").assertIsDisplayed()
    composeTestRule.onNodeWithText("この場所を削除").performClick()

    assertTrue(deleted)
  }

  @Test
  fun `施設を選んだ直後に同じ施設の場所があれば聞き、やめれば施設は付かない`() {
    setDetail(item(visitCount = 0), sameFacilityHolder = SameFacilityPlace(2L, "みなと喫茶"))

    pickFacility()

    // 保存の前、選んだ直後に聞く。
    composeTestRule.onNodeWithText("同じ施設の場所があります").assertIsDisplayed()
    composeTestRule.onNodeWithText("「みなと喫茶」にまとめる").assertIsDisplayed()
    composeTestRule.onNodeWithText("やめる").performClick()

    // 選んだ施設は付かないので、保存するものは無い。
    composeTestRule.onNodeWithText("同じ施設の場所があります").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeSave").assertDoesNotExist()
  }

  @Test
  fun `施設を選んだ直後に同じ施設の場所が無ければ保存で付ける`() {
    var saved = false
    setDetail(item(visitCount = 0), onSaveAll = { _, _ -> saved = true })

    pickFacility()

    composeTestRule.onNodeWithText("同じ施設の場所があります").assertDoesNotExist()
    composeTestRule.onNodeWithTag("placeSave").assertIsDisplayed().performClick()
    assertTrue(saved)
  }

  /** ⋮ の「Google で情報を取得」から、近くの候補「珈琲みなと」を選ぶ。 */
  private fun pickFacility() {
    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithText("Google で情報を取得").performClick()
    composeTestRule.onNodeWithText("珈琲みなと").performClick()
    composeTestRule.onNodeWithText("この施設を選ぶ").performClick()
    composeTestRule.waitForIdle()
  }

  @Test
  fun `立ち寄り記録がある場所は⋮の削除を押せず理由を添える`() {
    setDetail(item(visitCount = 2))

    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNode(hasText("この場所を削除") and hasAnyAncestor(hasTestTag("mapOverflowMenu"))).assertIsDisplayed()
    composeTestRule.onNodeWithText("立ち寄り記録があるため削除できません").assertIsDisplayed()
  }

  @Test
  fun `場所詳細のレイヤーで登録済みの場所を切り替える`() {
    var shown by mutableStateOf(false)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlaceDetailContent(
          item = item(visitCount = 0),
          visits = emptyList(),
          onBack = {},
          onOpenTrack = {},
          onDeleteRequest = {},
          placeEdit = PlaceEditUi.None,
          registeredPlaces = registeredPlaces(shown = shown, onToggle = { shown = !shown }),
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").assertStateDescription("なし").performClick()
    composeTestRule.onNodeWithText("登録済みの場所").performClick()
    assertTrue(shown)
    // パネルを開いたままでも、ボタンの表示はすぐ今の状態になる。
    composeTestRule.onNodeWithTag("mapLayersPanel").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").assertStateDescription("表示中")
    composeTestRule.onNodeWithTag("mapLayersFilteredBadge").assertDoesNotExist()
  }

  @Test
  fun `登録済みの場所を絞り込んでいるとレイヤーのボタンに点が付く`() {
    var filter by mutableStateOf(MapPlaceFilter())
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlaceDetailContent(
          item = item(visitCount = 0),
          visits = emptyList(),
          onBack = {},
          onOpenTrack = {},
          onDeleteRequest = {},
          placeEdit = PlaceEditUi.None,
          registeredPlaces = MapRegisteredPlaces(shown = true, filter = filter, onFilterChange = { filter = it }),
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("mapLayersFilteredBadge").assertDoesNotExist()
    filter = MapPlaceFilter(wishlisted = true)
    composeTestRule.onNodeWithTag("mapLayersFilteredBadge").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").assertStateDescription("絞り込み中")
  }

  private fun SemanticsNodeInteraction.assertStateDescription(value: String) = assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value))

  @Test
  fun `地図で選ぶは選ぶまで案内の帯を出し戻るでやめる`() {
    var cancelled = false
    composeTestRule.setContent {
      PathlyAndroidTheme {
        AddPlaceContent(
          onCancel = { cancelled = true },
          placeEdit = PlaceEditUi.None,
          registeredPlaces = registeredPlaces(shown = false, onToggle = {}),
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithText("地図で選んで登録").assertIsDisplayed()
    composeTestRule.onNodeWithText("地図をタップして場所を選ぶ").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").assertIsDisplayed()
    // 旧来の左下の「キャンセル」（今の言葉なら「やめる」）は戻るにまとめた。
    composeTestRule.onNodeWithText("やめる").assertDoesNotExist()

    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    assertTrue(cancelled)
  }

  @Test
  fun `マーカーのシートは見出しの行に名前と⋮があり下端に閉じると保存が並ぶ`() {
    var deleted = false
    var closed = false
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          PlaceEditorBody(
            item = item(visitCount = 0),
            visits = List(8) { visit(it.toLong()) },
            onSave = { _, _, _, _, _, _ -> },
            onDelete = { deleted = true },
            onOpenTrack = {},
            onFetchNearbyPois = { _, _ -> emptyList() },
            onSearchPredictions = { emptyList() },
            onFetchPrediction = { null },
            mergeActions = PlaceEditUi.None.mergeActions(),
            onClose = { closed = true },
          )
        }
      }
    }

    composeTestRule.onNodeWithText("喫茶ひなた").assertIsDisplayed()
    composeTestRule.onNodeWithText("保存").assertIsDisplayed()
    composeTestRule.onNodeWithText("閉じる").performClick()
    assertTrue(closed)

    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithTag("placeEditorMenu").assertIsDisplayed()
    composeTestRule.onNodeWithText("ほかの場所とまとめる").assertIsDisplayed()
    composeTestRule.onNodeWithText("この場所を削除").performClick()
    assertTrue(deleted)
  }

  private fun setDetail(
    item: PlaceListItem,
    visits: List<PlaceVisit> = emptyList(),
    onBack: () -> Unit = {},
    onDelete: () -> Unit = {},
    onSave: (note: String) -> Unit = {},
    onSaveAll: (name: String, note: String) -> Unit = { _, note -> onSave(note) },
    onSaved: () -> Unit = {},
    sameFacilityHolder: SameFacilityPlace? = null,
  ) {
    val placeEdit = object : PlaceEditUi by PlaceEditUi.None {
      override suspend fun nearbyPois(latitude: Double, longitude: Double): List<PlaceSearchResult> = listOf(PlaceSearchResult("g-minato", "珈琲みなと", null, null, 35.0, 139.0))

      override suspend fun placeHoldingFacility(googlePlaceId: String, exceptPlaceId: Long): SameFacilityPlace? = sameFacilityHolder

      override fun savePlaceEdits(
        item: PlaceListItem,
        name: String,
        note: String,
        wishlist: Boolean,
        priority: Priority,
        visited: Boolean,
        link: com.pathly.domain.model.PlaceSearchResult?,
        onSaved: (() -> Unit)?,
      ) {
        onSaveAll(name, note)
        onSaved?.invoke()
      }
    }
    composeTestRule.setContent {
      PathlyAndroidTheme {
        PlaceDetailContent(
          item = item,
          visits = visits,
          onBack = onBack,
          onOpenTrack = {},
          onDeleteRequest = onDelete,
          placeEdit = placeEdit,
          registeredPlaces = registeredPlaces(shown = false, onToggle = {}),
          mapContent = {},
          onSaved = onSaved,
        )
      }
    }
  }

  private fun registeredPlaces(shown: Boolean, onToggle: () -> Unit) = MapRegisteredPlaces(
    places = emptyList(),
    shown = shown,
    onToggle = onToggle,
    filter = MapPlaceFilter(),
    onFilterChange = {},
  )

  private fun item(visitCount: Int) = PlaceListItem(
    place = Place(
      id = 1,
      // 自分で付けた名前は空（名前欄が空で、見出しは Google 名）。名前欄と見出しで同じ文字が 2 つ出ないように。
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
    visitCount = visitCount,
  )

  private fun visit(trackId: Long) = PlaceVisit(
    trackId = trackId,
    outingDate = Date(trackId * 86_400_000L),
    arrivalTime = Date(trackId * 86_400_000L),
    departureTime = Date(trackId * 86_400_000L + 3_600_000L),
  )
}
