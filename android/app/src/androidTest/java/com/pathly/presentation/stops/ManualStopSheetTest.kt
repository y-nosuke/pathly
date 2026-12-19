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
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.usecase.LiveStopPlace
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

/**
 * 手動追加シートの「名前で検索」。地図に POI が出ていない場所を、名前で探して追加できることを見る。
 * 「今ここを立ち寄り」の場所の選び方（近くの登録済みの場所を既定で選ぶ・施設・新しい場所 → docs/specs/stops.md の「今ここを立ち寄り」）も見る。
 */
@RunWith(AndroidJUnit4::class)
class ManualStopSheetTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val facility = PlaceSearchResult(
    googlePlaceId = "gp-zoo",
    name = "テスト動物園",
    address = "東京都",
    category = null,
    latitude = 35.7,
    longitude = 139.7,
  )

  @Test
  fun mapPointOrigin_searchByName_picksFacilityWithItsCoordinates() {
    var confirmed: ManualStopInput? = null

    composeTestRule.setContent {
      PathlyAndroidTheme {
        ManualStopSheet(
          origin = ManualStopOrigin.MapPoint,
          latitude = 35.0,
          longitude = 139.0,
          points = samplePoints(),
          onFetchCandidates = { _, _ -> emptyList() },
          onConfirm = { confirmed = it },
          onCancel = {},
          onSearchPredictions = { query ->
            listOf(PlacePrediction(placeId = "gp-zoo", primaryText = "テスト動物園", secondaryText = query))
          },
          onFetchPrediction = { facility },
        )
      }
    }

    composeTestRule.onNodeWithText("店名・場所名で検索").performTextInput("どうぶつ")
    // 打鍵ごとには叩かない（デバウンス）ので、候補が出るまで待つ。
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText("テスト動物園").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("テスト動物園").performClick()

    // 選ぶと見出しが施設名になり、そのまま追加できる。
    composeTestRule.onNodeWithText("足す").performClick()

    val input = requireNotNull(confirmed)
    assertEquals("gp-zoo", input.googlePlaceId)
    assertEquals("テスト動物園", input.googleName)
    // 座標は指した地点ではなく施設のものを使う（他の経路と揃えるため）。
    assertEquals(35.7, input.latitude, 0.0001)
    assertEquals(139.7, input.longitude, 0.0001)
    // 自分で入力していないので、ユーザー名は残さない。
    assertEquals(null, input.name)
  }

  @Test
  fun poiOrigin_doesNotShowSearchField() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        ManualStopSheet(
          origin = ManualStopOrigin.Poi(name = "テストカフェ", googlePlaceId = "gp-cafe"),
          latitude = 35.0,
          longitude = 139.0,
          points = samplePoints(),
          onFetchCandidates = { _, _ -> emptyList() },
          onConfirm = {},
          onCancel = {},
          onSearchPredictions = { emptyList() },
          onFetchPrediction = { null },
        )
      }
    }

    // POI をタップした時点で施設は確定しているので、探し直す欄は出さない。
    composeTestRule.onNodeWithText("テストカフェ").assertIsDisplayed()
    assertEquals(0, composeTestRule.onAllNodesWithText("店名・場所名で検索").fetchSemanticsNodes().size)
  }

  // ---- 今ここを立ち寄り（→ docs/specs/stops.md の「今ここを立ち寄り」） ----

  private val nearbyShop = NearbyPlace(uuid(7), "スタバ 渋谷店", distanceMeters = 12.0)
  private val nearbyUnnamed = NearbyPlace(uuid(8), null, distanceMeters = 25.0)

  private fun setHereSheet(
    nearbyPlaces: List<NearbyPlace>,
    onStartHere: (LiveStopPlace) -> Unit,
    livePlace: NearbyPlace? = null,
  ) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        ManualStopSheet(
          origin = ManualStopOrigin.CurrentLocation,
          latitude = 35.0,
          longitude = 139.0,
          points = samplePoints(),
          onFetchCandidates = { _, _ -> listOf(facility) },
          onConfirm = {},
          onCancel = {},
          onFetchNearbyPlaces = { _, _ -> nearbyPlaces },
          livePlace = livePlace,
          liveStopArrival = livePlace?.let { Date(1_000) },
          onStartHere = { _, place -> onStartHere(place) },
        )
      }
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText("テスト動物園").fetchSemanticsNodes().isNotEmpty()
    }
  }

  @Test
  fun here_nearbyPlaceIsChosenByDefault_andStartsThere() {
    var started: LiveStopPlace? = null
    setHereSheet(listOf(nearbyShop, nearbyUnnamed), onStartHere = { started = it })

    composeTestRule.onNodeWithText("スタバ 渋谷店").assertIsDisplayed()
    composeTestRule.onNodeWithText("登録済み・12m").assertIsDisplayed()
    composeTestRule.onNodeWithText("名前の無い場所").assertIsDisplayed()
    composeTestRule.onNode(isSelectable() and hasText("スタバ 渋谷店")).assertIsSelected()

    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(LiveStopPlace.Existing(uuid(7)), started)
  }

  @Test
  fun foldedSheet_showsRestoreButton_andComesBack() {
    setHereSheet(listOf(nearbyShop), onStartHere = {})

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
    var started: LiveStopPlace? = null
    setHereSheet(listOf(nearbyShop), onStartHere = { started = it })

    // 名前欄にフォーカスした時点で「新しい場所」が選ばれる（打つ前に、既定の登録済みの場所から外れる）。
    composeTestRule.onNodeWithText("新しい場所の名前（任意）").performClick()
    composeTestRule.onNode(isSelectable() and hasText("新しい場所")).assertIsSelected()
    composeTestRule.onNode(isSelectable() and hasText("スタバ 渋谷店")).assertIsNotSelected()
    composeTestRule.onNodeWithText("新しい場所の名前（任意）").performTextInput("休憩所")
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(LiveStopPlace.New("休憩所"), started)
  }

  @Test
  fun here_facilityCanBeChosenInsteadOfTheDefault() {
    var started: LiveStopPlace? = null
    setHereSheet(listOf(nearbyShop), onStartHere = { started = it })

    composeTestRule.onNodeWithText("テスト動物園").performClick()
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(LiveStopPlace.Facility("gp-zoo", "テスト動物園", 35.7, 139.7), started)
  }

  @Test
  fun here_withoutNearbyPlaces_nothingIsChosen_andStartsAsANewPlace() {
    var started: LiveStopPlace? = null
    setHereSheet(emptyList(), onStartHere = { started = it })

    assertEquals(0, composeTestRule.onAllNodesWithText("登録済み", substring = true).fetchSemanticsNodes().size)
    composeTestRule.onNode(isSelectable() and hasText("新しい場所")).assertIsNotSelected()
    composeTestRule.onNodeWithText("立ち寄り中にする").performClick()

    assertEquals(LiveStopPlace.New(null), started)
  }

  @Test
  fun reassignLiveStop_currentPlaceIsChosenByDefault() {
    var started: LiveStopPlace? = null
    val current = NearbyPlace(uuid(9), "いまの店", distanceMeters = 0.0)
    setHereSheet(listOf(nearbyShop), onStartHere = { started = it }, livePlace = current)

    composeTestRule.onNodeWithText("場所を選び直す").assertIsDisplayed()
    composeTestRule.onNodeWithText("いまの場所").assertIsDisplayed()
    composeTestRule.onNode(isSelectable() and hasText("いまの店")).assertIsSelected()
    composeTestRule.onNodeWithText("この場所にする").performClick()

    assertEquals(LiveStopPlace.Existing(uuid(9)), started)
  }

  private fun samplePoints(): List<GpsPoint> = (0..4).map { index ->
    GpsPoint(
      id = index.toLong(),
      trackId = uuid(1),
      latitude = 35.0 + index * 0.001,
      longitude = 139.0 + index * 0.001,
      altitude = null,
      accuracy = 10f,
      speed = null,
      bearing = null,
      timestamp = Date(1640995200000L + index * 60_000L),
      createdAt = Date(0L),
    )
  }
}
