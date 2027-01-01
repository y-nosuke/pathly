package com.pathly.presentation.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PlacePrediction
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.SameFacilityPending
import com.pathly.domain.query.SameFacilityPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.StopId
import com.pathly.domain.track.PhotoArea
import com.pathly.domain.track.PhotoPlace
import com.pathly.domain.usecase.TrackEdit
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.history.photos.PhotoCandidates
import com.pathly.presentation.history.photos.PhotoInsertion
import com.pathly.presentation.history.photos.PhotoItem
import com.pathly.presentation.history.photos.PickedPhotos
import com.pathly.presentation.history.photos.TrackPhotosUi
import com.pathly.presentation.places.PlaceEditUi
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.testing.uuid
import com.pathly.ui.theme.PathlyAndroidTheme
import com.pathly.util.DateFormatters
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class TrackDetailScreenTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private lateinit var mockOnBackClick: () -> Unit

  @Before
  fun setup() {
    mockOnBackClick = mockk(relaxed = true)
  }

  @Test
  fun trackDetailScreen_layers_registeredPlacesToggleAndFilterOnlyWhenShown() {
    val track = createSampleTrack()
    var show by mutableStateOf(false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapPlaces = MapRegisteredPlaces(shown = show, onToggle = { show = !show }),
          mapContent = {},
        )
      }
    }

    // 登録済みの場所の表示・絞り込みは、上のバーのレイヤー［≋］の中にある。
    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").performClick()
    composeTestRule.onNodeWithTag("mapLayersPanel").assertIsDisplayed()
    // 表示 OFF のときは絞り込みを出さない。
    composeTestRule.onNodeWithText("行きたい").assertDoesNotExist()
    composeTestRule.onNodeWithText("登録済みの場所").performClick()
    composeTestRule.onNodeWithText("行きたい").assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_mapPlaceFilter_chipsChangeFilterAndActiveStateIsShown() {
    val track = createSampleTrack()
    var filter by mutableStateOf(MapPlaceFilter())

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapPlaces = MapRegisteredPlaces(shown = true, filter = filter, onFilterChange = { filter = it }),
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").performClick()
    // 行きたいのチップ: 指定なし → 行きたい → 行きたい以外。
    composeTestRule.onNodeWithText("行きたい").performClick()
    assertEquals(MapPlaceFilter(wishlisted = true), filter)
    composeTestRule.onNodeWithText("行きたい").performClick()
    assertEquals(MapPlaceFilter(wishlisted = false), filter)
    composeTestRule.onNodeWithText("行きたい以外").assertIsDisplayed()

    composeTestRule.onNodeWithText("すべて外す").performClick()
    assertEquals(MapPlaceFilter(), filter)
  }

  @Test
  fun trackDetailScreen_backButton_triggersCallback() {
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithContentDescription("戻る")
      .performClick()

    verify { mockOnBackClick() }
  }

  @Test
  fun trackDetailScreen_fitWholeTrackButton_isShownAndClickable() {
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    // 押しても画面は抜けない（地図を合わせ直すだけ）。
    composeTestRule
      .onNodeWithContentDescription("経路の全体を見る")
      .assertIsDisplayed()
      .assertHasClickAction()
      .performClick()

    verify(exactly = 0) { mockOnBackClick() }
  }

  @Test
  fun trackDetailScreen_fitWholeTrackButton_hiddenWithoutPoints() {
    val track = TrackView(
      id = uuid(1),
      startTime = Date(),
      endTime = Date(),
      isActive = false,
      points = emptyList(),
      createdAt = Date(),
      updatedAt = Date(),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithContentDescription("経路の全体を見る")
      .assertDoesNotExist()
  }

  @Test
  fun trackDetailScreen_bottomSheet_showsStatLabels() {
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    // 1行スタッツに距離（km）と地点数（点）が出る
    composeTestRule
      .onNodeWithText("km", substring = true)
      .assertIsDisplayed()

    composeTestRule
      .onNodeWithText("点", substring = true)
      .assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_bottomSheet_showsPointCountAndDistance() {
    val track = TrackView(
      id = uuid(1),
      startTime = Date(),
      endTime = Date(),
      isActive = false,
      points = createSamplePoints(8),
      createdAt = Date(),
      updatedAt = Date(),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    // 1行スタッツの地点数
    composeTestRule
      .onNodeWithText("8点", substring = true)
      .assertIsDisplayed()

    // 距離は実際の計算結果に依存するので km 表示があることだけ確認
    composeTestRule
      .onNodeWithText("km", substring = true)
      .assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_activeTrack_showsRecordingBadge() {
    val track = TrackView(
      id = uuid(456),
      startTime = Date(),
      endTime = null,
      isActive = true,
      points = createSamplePoints(3),
      createdAt = Date(),
      updatedAt = Date(),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    // 記録中は上のバーの下に記録中のピル（経過時間つき）と、シートの時刻の欄（「–記録中」）の2箇所に出る。
    // 部分一致だと両方に当たってしまうので、ピルの文字そのものを指す。
    composeTestRule
      .onNodeWithText("記録中")
      .assertIsDisplayed()
    composeTestRule
      .onNodeWithText("–記録中", substring = true)
      .assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_activeTrack_showsAddStopHereLikeRecordingScreen() {
    val track = TrackView(
      id = uuid(456),
      startTime = Date(),
      endTime = null,
      isActive = true,
      points = createSamplePoints(3),
      createdAt = Date(),
      updatedAt = Date(),
    )
    var target by mutableStateOf<ManualStopTarget?>(null)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          addStopHereTarget = target,
          mapContent = {},
        )
      }
    }

    // 記録中は記録画面と同じ名前・同じ並び。現在地が取れるまでは「今ここ」を押せない。
    composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").assertIsDisplayed().assertIsNotEnabled()
    composeTestRule.onNodeWithContentDescription("地図で指して足す").assertIsDisplayed()

    target = ManualStopTarget(35.0, 139.0, ManualStopOrigin.CurrentLocation)
    composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").assertIsEnabled()
  }

  @Test
  fun trackDetailScreen_completedTrack_hasNoAddStopHere() {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = createSampleTrack(isActive = false),
          onBackClick = mockOnBackClick,
          // 現在地があっても、記録が終わった経路には出さない。
          addStopHereTarget = ManualStopTarget(35.0, 139.0, ManualStopOrigin.CurrentLocation),
          mapContent = {},
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("今ここを立ち寄り").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("地図で指して足す").assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_completedTrack_doesNotShowRecordingBadge() {
    val track = createSampleTrack(isActive = false)

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText("記録中", substring = true)
      .assertDoesNotExist()
  }

  @Test
  fun trackDetailScreen_emptyTrack_showsNoDataMessage() {
    val track = TrackView(
      id = uuid(1),
      startTime = Date(),
      endTime = Date(),
      isActive = false,
      points = emptyList(),
      createdAt = Date(),
      updatedAt = Date(),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText("GPSデータがありません")
      .assertIsDisplayed()

    // 1行スタッツの距離は 0.0 km
    composeTestRule
      .onNodeWithText("0.0 km", substring = true)
      .assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_duration_showsHoursAndMinutes() {
    val startTime = Date(1640995200000L) // 2022-01-01 00:00:00 UTC
    val endTime = Date(1640995200000L + 3661000L) // 1時間1分後

    val track = TrackView(
      id = uuid(1),
      startTime = startTime,
      endTime = endTime,
      isActive = false,
      points = createSamplePoints(2),
      createdAt = startTime,
      updatedAt = endTime,
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    // 所要時間は差分のためタイムゾーン非依存。サブタイトル内に含まれる
    composeTestRule
      .onNodeWithText("1時間1分", substring = true)
      .assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_shortDuration_showsMinutesOnly() {
    val startTime = Date(1640995200000L) // 2022-01-01 00:00:00 UTC
    val endTime = Date(1640995200000L + 1800000L) // 30分後

    val track = TrackView(
      id = uuid(1),
      startTime = startTime,
      endTime = endTime,
      isActive = false,
      points = createSamplePoints(2),
      createdAt = startTime,
      updatedAt = endTime,
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    composeTestRule
      .onNodeWithText("30分", substring = true)
      .assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_showsStopWithPlaceName() {
    val track = createSampleTrack()
    val stops = listOf(sampleStop(name = "テストカフェ"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
        )
      }
    }

    composeTestRule.onNodeWithText("立ち寄り1件", substring = true).assertIsDisplayed()
    // 立ち寄り行はボトムシートのピーク（部分展開）より下にあり画面外になり得るため、
    // 表示（displayed）ではなく存在（exists）で検証する。
    composeTestRule.onNodeWithText("テストカフェ").assertExists()
  }

  @Test
  fun trackDetailScreen_unnamedDetectedStop_offersToChoosePlace() {
    val track = createSampleTrack()
    val unnamed = sampleStop(id = uuid(1), placeId = uuid(1))
    val stops = listOf(
      unnamed.copy(place = unnamed.place.copy(isAutoDetected = true)),
      // 自分で選んだ未命名の場所には出さない。
      sampleStop(id = uuid(2), placeId = uuid(2)),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(track = track, onBackClick = mockOnBackClick, mapContent = {}, stops = stops)
      }
    }

    composeTestRule.onAllNodesWithText("場所を選ぶ ›").assertCountEquals(1)
    composeTestRule.onNodeWithText("場所を選ぶ ›").performSemanticsAction(SemanticsActions.OnClick)
    composeTestRule.onNodeWithText("場所を選び直す").assertExists()
  }

  @Test
  fun trackDetailScreen_editButton_opensDialogAndSaveTriggersCallback() {
    val onEdit = mockk<(StopView, String) -> Unit>(relaxed = true)
    val track = createSampleTrack()
    val stops = listOf(sampleStop(placeId = uuid(9), name = "旧名"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          stopActions = TrackStopActions(onEditPlaceName = onEdit),
        )
      }
    }

    // 行タップは地図フォーカス。名前編集は「操作」メニュー→「名前を編集」から。
    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("名前を編集").performClick()
    composeTestRule.onNodeWithText("場所の名前").assertIsDisplayed()
    // 経路の［保存］まで待つので「決める」。名前が変わるまでは押せない（経路・場所の名前のダイアログで同じ → NameDialog）。
    composeTestRule.onNodeWithText("決める").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("placeNameField").performTextReplacement("新名")
    composeTestRule.onNodeWithText("決める").performClick()

    verify { onEdit(stops.single(), "新名") }
  }

  @Test
  fun trackDetailScreen_deleteButton_immediatelyTriggersDeleteStops() {
    val onDeleteStops = mockk<(List<Uuid>) -> Unit>(relaxed = true)
    val track = createSampleTrack()
    val stops = listOf(sampleStop(placeId = uuid(9), name = "テストカフェ"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          stopActions = TrackStopActions(onDelete = onDeleteStops),
        )
      }
    }

    // 確認ダイアログは出さず、「操作」メニュー→「削除」で下書きに溜める（戻すのは一つ戻す → adr/0081）。
    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("削除").performClick()

    verify { onDeleteStops(listOf(uuid(1))) }
  }

  @Test
  fun trackDetailScreen_unresolvedPlaces_showsResolveButtonAndTriggersCallback() {
    val onResolve = mockk<() -> Unit>(relaxed = true)
    val track = createSampleTrack()
    val stops = listOf(sampleStop(name = null))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          unresolvedCount = 1,
          stopActions = TrackStopActions(onResolveNames = onResolve),
        )
      }
    }

    composeTestRule.onNodeWithText("場所を取得", substring = true).performClick()
    verify { onResolve() }
  }

  @Test
  fun trackDetailScreen_longPressStop_entersSelectionAndBatchDeleteTriggersCallback() {
    val onDeleteStops = mockk<(List<Uuid>) -> Unit>(relaxed = true)
    val track = createSampleTrack()
    val stops = listOf(sampleStop(placeId = uuid(9), name = "テストカフェ"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          stopActions = TrackStopActions(onDelete = onDeleteStops),
        )
      }
    }

    // 長押しで選択モードに入り、その行が選択される。
    composeTestRule.onNodeWithText("テストカフェ").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1件選択中").assertIsDisplayed()

    // 選択バーの「削除」で即座に一括削除コールバック（確認ダイアログなし）。
    composeTestRule.onNodeWithText("削除").performClick()

    verify { onDeleteStops(listOf(uuid(1))) }
  }

  @Test
  fun trackDetailScreen_stopWishlistFlag_showsStateByPlaceWithDraftOnTop_andTogglesTheStop() {
    val onToggle = mockk<(StopView) -> Unit>(relaxed = true)
    val track = createSampleTrack()
    // 動物園（place 9）に 2 回、売店（place 10）に 1 回。行きたいに入っているのは動物園だけ。
    val stops = listOf(
      sampleStop(id = uuid(1), placeId = uuid(9), name = "動物園"),
      sampleStop(id = uuid(2), placeId = uuid(10), name = "売店"),
      sampleStop(id = uuid(3), placeId = uuid(9), name = "動物園"),
    )
    var edit by mutableStateOf(TrackEditUi())
    var registered by mutableStateOf(
      listOf(
        RegisteredPlace(placeId = uuid(9), name = "動物園", latitude = 35.0, longitude = 139.0, isWishlisted = true),
        RegisteredPlace(placeId = uuid(10), name = "売店", latitude = 35.0, longitude = 139.0),
      ),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          mapPlaces = MapRegisteredPlaces(places = registered),
          edit = edit,
          stopActions = TrackStopActions(onToggleWishlist = onToggle),
        )
      }
    }

    // 旗は場所単位: 動物園の 2 行は塗り（外す）、売店は輪郭（追加）。
    composeTestRule.onAllNodesWithContentDescription("行きたいから外す").assertCountEquals(2)
    composeTestRule.onAllNodesWithContentDescription("行きたいに入れる").assertCountEquals(1)

    // ワンタップで、その立ち寄りを渡す。
    composeTestRule.onNodeWithContentDescription("行きたいに入れる").performClick()
    verify { onToggle(stops[1]) }

    // 溜めている変更（まだ保存していない）は、保存済みの旗に重ねて見せる。
    edit = TrackEditUi(hasChanges = true, wishlistFlags = mapOf(uuid(9) to WishlistFlag.NONE))
    composeTestRule.onAllNodesWithContentDescription("行きたいから外す").assertCountEquals(0)
    edit = TrackEditUi()

    // DB の変化（登録済みの場所の一覧が流れ直す）で、旗の見た目が変わる。
    registered = registered.map { it.copy(isWishlisted = true) }
    composeTestRule.onAllNodesWithContentDescription("行きたいから外す").assertCountEquals(3)
    composeTestRule.onAllNodesWithContentDescription("行きたいに入れる").assertCountEquals(0)
  }

  @Test
  fun trackDetailScreen_stopWishlistFlag_hiddenInSelectionMode() {
    val track = createSampleTrack()
    val stops = listOf(sampleStop(id = uuid(1), placeId = uuid(9), name = "動物園"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(track = track, onBackClick = mockOnBackClick, mapContent = {}, stops = stops)
      }
    }

    composeTestRule.onNodeWithContentDescription("行きたいに入れる").assertIsDisplayed()
    composeTestRule.onNodeWithText("動物園").performTouchInput { longClick() }
    composeTestRule.onAllNodesWithContentDescription("行きたいに入れる").assertCountEquals(0)
  }

  @Test
  fun trackDetailScreen_stopWeather_showsOnItsRowWithCredit() {
    val track = createSampleTrack()
    val stops = listOf(
      sampleStop(id = uuid(1), placeId = uuid(9), name = "動物園"),
      sampleStop(id = uuid(2), placeId = uuid(10), name = "売店"),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          stopWeather = mapOf(uuid(1) to StopWeatherState.Available(HourlyWeather(WeatherCondition.RAIN, 6, 2.0))),
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("雨、6度、降水量2mm", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onAllNodesWithTag("stopWeather", useUnmergedTree = true).assertCountEquals(1)
    composeTestRule.onNodeWithTag("stopWeatherCredit").assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_selectSamePlaceStops_mergeTriggersCallback() {
    val onMergeStops = mockk<(List<Uuid>) -> Unit>(relaxed = true)
    val track = createSampleTrack()
    // 同じ場所（place 9）への2件。広い敷地で1回の外出に複数付いたのを想定。
    val stops = listOf(
      sampleStop(id = uuid(1), placeId = uuid(9), name = "動物園"),
      sampleStop(id = uuid(2), placeId = uuid(9), name = "動物園"),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          stopActions = TrackStopActions(onMerge = onMergeStops),
        )
      }
    }

    // 長押しで選択モードに入り、すべて選ぶで2件そろえてから「まとめる」。
    composeTestRule.onAllNodesWithText("動物園")[0].performTouchInput { longClick() }
    composeTestRule.onNodeWithText("すべて選ぶ").performClick()
    composeTestRule.onNodeWithText("2件選択中").assertIsDisplayed()
    composeTestRule.onNodeWithText("まとめる").performClick()

    verify { onMergeStops(listOf(uuid(1), uuid(2))) }
  }

  @Test
  fun trackDetailScreen_selectDifferentPlaceStops_mergeIsDisabled() {
    val track = createSampleTrack()
    // 場所が違う2件は、どれが正か決められないのでまとめさせない（→ adr/0024）。
    val stops = listOf(
      sampleStop(id = uuid(1), placeId = uuid(9), name = "動物園"),
      sampleStop(id = uuid(2), placeId = uuid(10), name = "売店"),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
        )
      }
    }

    composeTestRule.onNodeWithText("動物園").performTouchInput { longClick() }
    composeTestRule.onNodeWithText("すべて選ぶ").performClick()
    composeTestRule.onNodeWithText("まとめる").assertIsNotEnabled()
  }

  @Test
  fun trackDetailScreen_editStopDuration_savesRangeFromTrackPoints() {
    val onUpdateStopDuration = mockk<(Uuid, Date, Date) -> Unit>(relaxed = true)
    val track = createSampleTrack()
    val stops = listOf(sampleStop(placeId = uuid(9), name = "テストカフェ"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = stops,
          stopActions = TrackStopActions(onUpdateDuration = onUpdateStopDuration),
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("滞在時間を編集").performClick()
    composeTestRule.onNodeWithText("決める").performClick()

    // 触らずに決めれば（立ち寄り中でなければ、確定は下書きへの「決める」）、保存済みの時刻に最も近い軌跡点の時刻がそのまま渡る。
    val points = track.smoothedPoints
    verify { onUpdateStopDuration(uuid(1), points.first().timestamp, points.last().timestamp) }
  }

  @Test
  fun trackDetailScreen_manualAdd_searchByNameOpensSheetForThatFacility() {
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          stops = emptyList(),
          // 名前での検索は場所の編集から引く（ほかは何もしない）。
          placeEdit = object : PlaceEditUi by PlaceEditUi.None {
            override suspend fun predictPlaces(query: String) = listOf(PlacePrediction(placeId = "gp-zoo", primaryText = "テスト動物園", secondaryText = query))

            override suspend fun fetchPlaceResult(placeId: String) = PlaceSearchResult(
              googlePlaceId = "gp-zoo",
              name = "テスト動物園",
              address = "東京都",
              category = null,
              latitude = 35.0,
              longitude = 139.0,
            )
          },
        )
      }
    }

    // 地図をタップできない場所（地図に POI が出ていない施設）は、名前から選んで足せる。
    composeTestRule.onNodeWithContentDescription("地図で指して足す").performClick()
    composeTestRule.onNodeWithText("店名・場所名で検索").performTextInput("どうぶつ")
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText("テスト動物園").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onAllNodesWithText("テスト動物園")[0].performClick()

    // 施設をタップしたときと同じ入力シートに進む（滞在区間の調整つき）。
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithText("足す").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("スライダーで大まかに、＋/− で1点ずつ微調整できます。").assertIsDisplayed()
  }

  /**
   * ViewModel と同じく下書きを持って経路詳細を出す（→ adr/0081）。保存は [onSave] に溜めた操作を渡し、書けたかを返してもらう。
   * 書けたら下書きを捨てる（保存した姿の読み直しは ViewModel の受け持ちなので、ここでは見ない）。
   */
  @Composable
  private fun TrackDetailWithDraft(
    track: TrackView,
    stops: List<StopView> = emptyList(),
    onBackClick: () -> Unit = mockOnBackClick,
    onSave: (edits: List<TrackEdit>) -> Boolean = { true },
  ) {
    var draft by remember { mutableStateOf(TrackEditDraft()) }
    val preview by produceState<TrackEditPreview?>(null, draft) { value = previewTrackEdits(track, stops, draft.edits, emptyList()) }
    val add: (TrackEdit) -> Unit = { draft = draft.with(it) }
    TrackDetailScreen(
      track = preview?.applyTo(track) ?: track,
      stops = preview?.stops ?: stops,
      onBackClick = onBackClick,
      mapContent = {},
      onRenameTrack = { add(TrackEdit.Rename(it)) },
      onToggleFavorite = { add(TrackEdit.ChangeFavorite(!(preview?.favorite ?: track.isFavorite))) },
      stopActions = TrackStopActions(
        onDelete = { ids -> add(TrackEdit.RemoveStops(ids.mapTo(HashSet(), ::StopId))) },
        onMerge = { ids -> add(TrackEdit.MergeStops(ids.mapTo(HashSet(), ::StopId))) },
      ),
      edit = TrackEditUi(
        hasChanges = preview?.hasChanges == true,
        isSaving = draft.isSaving,
        canUndo = draft.canUndo,
        canRedo = draft.canRedo,
        onSave = { onDone ->
          val saved = onSave(draft.edits)
          if (saved) draft = TrackEditDraft()
          onDone(saved)
        },
        onUndo = { draft = draft.undone() },
        onRedo = { draft = draft.redone() },
        onDiscard = { draft = TrackEditDraft() },
      ),
    )
  }

  @Test
  fun trackDetailScreen_unnamedTrack_renameDecidesThenSavesWithTheOtherEdits() {
    val saved = mutableListOf<List<TrackEdit>>()
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailWithDraft(track = track, onSave = {
          saved += it
          true
        })
      }
    }

    // 変更が無いうちは［保存］の行を出さない。
    composeTestRule.onNodeWithTag("trackSave").assertDoesNotExist()
    // 名前の編集は見出しのタップ（未命名は色を付けた「名前を付ける」。⋮ には重ねない → adr/0078）。
    composeTestRule.onNodeWithText("名前を付ける").performClick()
    composeTestRule.onNodeWithText("経路の名前").assertIsDisplayed()
    // 何も入れていないうちは決められない。
    composeTestRule.onNodeWithText("決める").assertIsNotEnabled()
    // 欄の名札は、名前が無いときに見出しになる日付。
    composeTestRule.onNode(hasSetTextAction()).assert(hasText(DateFormatters.date(track.startTime))).performTextInput("鎌倉さんぽ")
    composeTestRule.onNodeWithText("決める").performClick()
    // ハートも下書きに溜まる（一覧のハートと違い、すぐは入らない）。
    composeTestRule.onNodeWithContentDescription("お気に入りに入れる").performClick()

    // 決めただけではまだ入らない。見出しはすぐ決めた名前になり、シートの下端に［保存］が出る。
    assertTrue(saved.isEmpty())
    composeTestRule.onNodeWithText("鎌倉さんぽ").assertIsDisplayed()
    composeTestRule.onNodeWithTag("trackSave").performClick()
    // 名前とハートを 1 回の保存で渡す。
    assertEquals(listOf(listOf(TrackEdit.Rename("鎌倉さんぽ"), TrackEdit.ChangeFavorite(true))), saved)
    // 画面に残り、「保存しました」を出す。
    composeTestRule.onNodeWithText("保存しました").assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_unsavedEdits_backAsksAndSaveWritesThenLeaves() {
    val saved = mutableListOf<List<TrackEdit>>()
    var backed = false
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailWithDraft(track = track, onBackClick = { backed = true }, onSave = {
          saved += it
          true
        })
      }
    }

    composeTestRule.onNodeWithText("名前を付ける").performClick()
    composeTestRule.onNode(hasSetTextAction()).performTextInput("鎌倉さんぽ")
    composeTestRule.onNodeWithText("決める").performClick()

    // 保存していない変更があるまま戻ると聞く。［編集を続ける］なら戻らない。
    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithText("保存していない変更があります").assertIsDisplayed()
    composeTestRule.onNodeWithTag("unsavedKeepEditing").performClick()
    assertFalse(backed)

    // ［保存］なら、書き終えてから戻る。
    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedSave").performClick()
    assertEquals(listOf(listOf(TrackEdit.Rename("鎌倉さんぽ"))), saved)
    assertTrue(backed)
  }

  @Test
  fun trackDetailScreen_unsavedStopEdits_backAndDiscard_leavesWithoutSaving() {
    val saved = mutableListOf<List<TrackEdit>>()
    var backed = false
    val track = createSampleTrack()
    val stops = listOf(sampleStop(placeId = uuid(9), name = "テストカフェ"))

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailWithDraft(track = track, stops = stops, onBackClick = { backed = true }, onSave = {
          saved += it
          true
        })
      }
    }

    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("削除").performClick()
    composeTestRule.onNodeWithText("テストカフェ").assertDoesNotExist()

    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedDiscard").performClick()

    assertTrue(backed)
    assertTrue(saved.isEmpty())
  }

  @Test
  fun trackDetailScreen_saveFails_staysWithEdits() {
    var backed = false
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        // 書けなかった。
        TrackDetailWithDraft(track = track, onBackClick = { backed = true }, onSave = { false })
      }
    }

    composeTestRule.onNodeWithText("名前を付ける").performClick()
    composeTestRule.onNode(hasSetTextAction()).performTextInput("鎌倉さんぽ")
    composeTestRule.onNodeWithText("決める").performClick()
    composeTestRule.onNodeWithContentDescription("戻る").performClick()
    composeTestRule.onNodeWithTag("unsavedSave").performClick()

    // 書けなかったら戻らず、決めた名前と［保存］が残る（もう一度保存できる）。
    assertFalse(backed)
    composeTestRule.onNodeWithText("鎌倉さんぽ").assertExists()
    composeTestRule.onNodeWithTag("trackSave").assertIsEnabled()
  }

  @Test
  fun trackDetailScreen_deleteAndMerge_undoAndRedoWithoutSnackbar() {
    val track = createSampleTrack()
    val stops = listOf(
      sampleStop(id = uuid(1), placeId = uuid(9), name = "動物園"),
      sampleStop(id = uuid(2), placeId = uuid(9), name = "動物園"),
    )

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailWithDraft(track = track, stops = stops)
      }
    }

    // まとめても確認もスナックバーも出ず、一覧が 1 行になる。
    composeTestRule.onAllNodesWithText("動物園")[0].performTouchInput { longClick() }
    composeTestRule.onNodeWithText("すべて選ぶ").performClick()
    composeTestRule.onNodeWithText("まとめる").performClick()
    composeTestRule.onAllNodesWithText("動物園").assertCountEquals(1)
    composeTestRule.onNodeWithText("取り消す").assertDoesNotExist()

    // 一つ戻すで 2 行に戻り、一つ進めるでまた 1 行になる。
    composeTestRule.onNodeWithTag("trackUndo").performClick()
    composeTestRule.onAllNodesWithText("動物園").assertCountEquals(2)
    composeTestRule.onNodeWithTag("trackRedo").performClick()
    composeTestRule.onAllNodesWithText("動物園").assertCountEquals(1)

    // 戻して保存済みと同じになれば、保存は押せない（戻す・進めるがあるので行は出たまま）。
    composeTestRule.onNodeWithTag("trackUndo").performClick()
    composeTestRule.onNodeWithTag("trackSave").assertIsNotEnabled()
  }

  @Test
  fun trackDetailScreen_namedTrack_showsNameAsHeadingWithDateBelow() {
    val track = createSampleTrack().copy(name = "鎌倉さんぽ")

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
        )
      }
    }

    // 一覧のカードと同じ見せ方: 上のバーの見出しが名前、日付は副題。押せると分かるよう鉛筆を添える。
    composeTestRule.onNodeWithText("鎌倉さんぽ").assertIsDisplayed()
    composeTestRule.onNodeWithText("2022年1月1日(土)").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mapBackTitleEditIcon", useUnmergedTree = true).assertIsDisplayed()
    // 名前とお気に入りは見えている入口があるので ⋮ に重ねない（→ adr/0078）。
    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithTag("mapOverflowMenu").assertIsDisplayed()
    composeTestRule.onNode(hasText("名前を編集") and hasAnyAncestor(hasTestTag("mapOverflowMenu"))).assertDoesNotExist()
    composeTestRule.onNode(hasText("お気に入り", substring = true) and hasAnyAncestor(hasTestTag("mapOverflowMenu"))).assertDoesNotExist()
  }

  @Test
  fun trackDetailScreen_titleClick_opensRenameDialog() {
    val track = createSampleTrack().copy(name = "鎌倉さんぽ")

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(track = track, onBackClick = mockOnBackClick, mapContent = {})
      }
    }

    composeTestRule.onNodeWithText("鎌倉さんぽ").performClick()
    composeTestRule.onNodeWithText("経路の名前").assertIsDisplayed()
  }

  @Test
  fun trackDetailScreen_favoriteButton_togglesAndLabelFollowsState() {
    val onToggleFavorite = mockk<() -> Unit>(relaxed = true)
    var track by mutableStateOf(createSampleTrack())

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          onToggleFavorite = onToggleFavorite,
        )
      }
    }

    // お気に入りは上のバーのハート（その場で切り替えるものは ⋮ にしまわない → adr/0078）。
    composeTestRule.onNodeWithContentDescription("お気に入りに入れる").performClick()
    verify { onToggleFavorite() }

    // お気に入りの経路では「外す」になる。
    track = track.copy(isFavorite = true)
    composeTestRule.onNodeWithContentDescription("お気に入りから外す").assertIsDisplayed()
  }

  // 経路の削除は ⋮ の中。確かめずに消す予定にし（取り消しはアプリ全体のスナックバー）、記録中の経路には出さない。
  @Test
  fun trackDetailScreen_menu_deleteTrack_onlyWhenNotRecording() {
    val onDeleteTrack = mockk<() -> Unit>(relaxed = true)
    var track by mutableStateOf(createSampleTrack())

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          onDeleteTrack = onDeleteTrack,
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithText("この記録を削除").performClick()
    verify { onDeleteTrack() }
    // 確認のダイアログは出さない。
    composeTestRule.onNodeWithText("削除しますか", substring = true).assertDoesNotExist()

    track = track.copy(isActive = true, endTime = null)
    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithText("この記録を削除").assertDoesNotExist()
  }

  @Test
  fun trackDetailScreen_menu_reanalyzeStartsReanalysis() {
    val onStart = mockk<() -> Unit>(relaxed = true)
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          reanalysis = StopReanalysis(onStart = onStart),
        )
      }
    }

    // 再解析はたまにしか使わないので ⋮ の中（シートには出さない）。
    composeTestRule.onNodeWithText("再解析").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("その他の操作").performClick()
    composeTestRule.onNodeWithText("再解析").performClick()
    verify { onStart() }
  }

  @Test
  fun trackDetailScreen_sameFacilityPending_showsTodoBannerAndOpensReview() {
    val onOpen = mockk<() -> Unit>(relaxed = true)
    val track = createSampleTrack()

    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(
          track = track,
          onBackClick = mockOnBackClick,
          mapContent = {},
          sameFacility = SameFacilityReview(pending = listOf(SameFacilityPending(placeId = uuid(9), placeName = "動物園", other = SameFacilityPlace(placeId = uuid(10), name = "動物園"))), onOpen = onOpen),
        )
      }
    }

    // 出ているときだけの「やること」は、シートの先頭の帯で目立たせる。
    composeTestRule.onNodeWithText("同じ施設の確認待ち 1件").performClick()
    verify { onOpen() }
  }

  // ---- 写真（→ docs/specs/photos.md） ----

  private fun setPhotoContent(photos: TrackPhotosUi, isActive: Boolean = false) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(track = createSampleTrack(isActive = isActive), onBackClick = mockOnBackClick, stops = listOf(sampleStop(name = "カフェ")), photos = photos, mapContent = {})
      }
    }
  }

  private fun photoItem(n: Long, at: Long = 1640995200000L) = PhotoItem(uuid(n), null, Instant.ofEpochMilli(at), null)

  @Test
  fun photos_bannerOpensAddScreen_withNothingSelected() {
    val candidates = listOf(GalleryPhoto("content://none/1", Instant.ofEpochMilli(1640995260000L)), GalleryPhoto("content://none/2", Instant.ofEpochMilli(1640995320000L)))
    var added: List<GalleryPhoto>? = null
    setPhotoContent(TrackPhotosUi(candidates = PhotoCandidates(PhotoAccess.ALL, candidates), onAdd = { selected, _ -> added = selected }))

    composeTestRule.onNodeWithText("写真の候補 2件").performClick()
    composeTestRule.onNodeWithText("0件を追加").assertIsNotEnabled()
    composeTestRule.onNodeWithText("すべて選ぶ").performClick()
    composeTestRule.onNodeWithText("2件を追加").performClick()

    assertEquals(candidates, added)
    composeTestRule.onNodeWithTag("photoAddScreen").assertDoesNotExist()
  }

  @Test
  fun photos_picked_areListedCheckedAndAdded() {
    val picked = GalleryPhoto("content://none/9", Instant.ofEpochMilli(1640995260000L))
    var added: List<GalleryPhoto>? = null
    setPhotoContent(TrackPhotosUi(picked = PickedPhotos(listOf(picked), toCheck = listOf(picked.uri)), onAdd = { selected, _ -> added = selected }))

    composeTestRule.onNodeWithText("このお出掛けの写真を追加").performClick()
    composeTestRule.onNodeWithText("ほかから選んだ写真").assertIsDisplayed()
    composeTestRule.onNodeWithText("1件を追加").performClick()

    assertEquals(listOf(picked), added)
  }

  @Test
  fun photos_withoutPermission_bannerStillOpensAddScreen() {
    setPhotoContent(TrackPhotosUi())

    composeTestRule.onNodeWithText("このお出掛けの写真を追加").performClick()

    composeTestRule.onNodeWithText("候補を出すには写真の許可が必要").assertIsDisplayed()
    composeTestRule.onNodeWithText("ほかの写真を選ぶ").assertIsDisplayed()
  }

  @Test
  fun photos_layerSwitch_togglesPhotosOnMap() {
    var toggled = 0
    setPhotoContent(TrackPhotosUi(onToggleShowOnMap = { toggled++ }))

    composeTestRule.onNodeWithContentDescription("地図に重ねるもの").performClick()
    composeTestRule.onNodeWithText("写真").performClick()

    assertEquals(1, toggled)
  }

  @Test
  fun photos_movingInterval_canBePressed() {
    // 記録の開始から立ち寄りに着くまでに撮った写真は、行の間の「移動中」に並ぶ。
    val track = createSampleTrack(isActive = false)
    val start = track.startTime.time
    val stop = sampleStop(name = "カフェ").copy(arrivalTime = Date(start + 120_000L))
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(track = track, onBackClick = mockOnBackClick, stops = listOf(stop), photos = TrackPhotosUi(photos = listOf(photoItem(1, at = start + 60_000L))), mapContent = {})
      }
    }

    composeTestRule.onNodeWithTag("movingPhotos").assertHasClickAction()
  }

  @Test
  fun photos_recordingTrack_hasNoBannerAndNoRowMenuItem() {
    setPhotoContent(TrackPhotosUi(), isActive = true)

    composeTestRule.onNodeWithText("このお出掛けの写真を追加").assertDoesNotExist()
    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("写真を追加").assertDoesNotExist()
  }

  @Test
  fun photoBanner_isHiddenUntilPhotosAndCandidatesAreLoaded() {
    setPhotoContent(TrackPhotosUi(loaded = false))

    composeTestRule.onNodeWithText("このお出掛けの写真を追加").assertDoesNotExist()
  }

  @Test
  fun photos_thumbnailsOverflowToMore_andBannerHidden() {
    setPhotoContent(TrackPhotosUi(photos = (1L..6L).map { photoItem(it) }))

    composeTestRule.onNodeWithText("このお出掛けの写真を追加").assertDoesNotExist()
    composeTestRule.onAllNodesWithTag("photoThumbnail").assertCountEquals(3)
    composeTestRule.onNodeWithText("+3").assertIsDisplayed()
  }

  @Test
  fun photos_viewer_changesStopAndRemoves() {
    var assigned: Pair<Uuid, Uuid?>? = null
    var removed: Uuid? = null
    setPhotoContent(TrackPhotosUi(photos = listOf(photoItem(7)), onSetStop = { id, stopId -> assigned = id to stopId }, onRemove = { removed = it }))

    composeTestRule.onNodeWithTag("photoThumbnail").performClick()
    composeTestRule.onNodeWithTag("photoViewer").assertIsDisplayed()
    composeTestRule.onAllNodesWithText("画像がありません", useUnmergedTree = true).assertCountEquals(2)
    composeTestRule.onNodeWithText("立ち寄りを変える").performClick()
    composeTestRule.onNodeWithText("指定なし（撮った時刻で並べる）").assertIsDisplayed()
    composeTestRule.onAllNodesWithText("カフェ").onLast().performClick()
    assertEquals(uuid(7) to uuid(1), assigned)
    composeTestRule.onNodeWithText("外す").performClick()
    assertEquals(uuid(7), removed)
  }

  private fun undatedItem(n: Long) = PhotoItem(uuid(n), null, null, null)

  @Test
  fun photos_unknownTime_areAllListedInTheirOwnSection() {
    setPhotoContent(TrackPhotosUi(photos = (1L..6L).map { undatedItem(it) }))

    composeTestRule.onNodeWithText("撮影日時なし").assertIsDisplayed()
    composeTestRule.onAllNodesWithTag("photoThumbnail").assertCountEquals(6)
    composeTestRule.onNodeWithTag("photoMore").assertDoesNotExist()
  }

  // 開始前に、撮影日時のある写真 1 枚と、ない写真 2 枚。画面には 1・2・3 の順で並ぶ。
  private fun beforeStartPhotos() = listOf(photoItem(1, at = 1640000000000L)) + (2L..3L).map { undatedItem(it).copy(area = PhotoArea.BEFORE_START, position = it.toInt()) }

  // [index] 枚目の写真を長押しして掴み、[target] の位置（画面全体の座標）へ運んで離す。
  private fun dragThumbnail(index: Int, target: () -> Offset) {
    fun source() = composeTestRule.onAllNodesWithTag("photoThumbnail")[index]
    source().performTouchInput {
      down(center)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
      moveBy(Offset(viewConfiguration.touchSlop * 2, 0f))
    }
    composeTestRule.waitForIdle()
    // 掴むと「ここに置く」の枠が出て位置がずれるので、行き先は出た後に読む。
    val to = target()
    val origin = source().fetchSemanticsNode().boundsInRoot.topLeft
    source().performTouchInput {
      moveTo(to - origin)
      up()
    }
    composeTestRule.waitForIdle()
  }

  @Test
  fun photos_longPress_liftsThePhotoBeforeItMoves() {
    setPhotoContent(TrackPhotosUi(photos = (1L..2L).map { undatedItem(it) }))

    composeTestRule.onAllNodesWithTag("photoThumbnail")[0].performTouchInput {
      down(center)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
    }
    // 指を動かさないので、長押しの待ちは画面の時計を進めて終える。
    composeTestRule.mainClock.advanceTimeBy(1_000)
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("photoDragGhost").assertExists()
    // 掴んだ写真は動かさないので、上の枠ほど画面の外に出る。すぐ上の枠は見える。
    composeTestRule.onNodeWithTag("photoDrop:undated").assertIsDisplayed()
    composeTestRule.onNodeWithTag("photoDrop:afterEnd").assertIsDisplayed()
  }

  @Test
  fun photos_drag_releasedBelowTheList_dropsAtTheShownEnd() {
    var place: PhotoPlace? = PhotoPlace(PhotoArea.BEFORE_START)
    var inserted = false
    setPhotoContent(
      TrackPhotosUi(
        photos = beforeStartPhotos(),
        onInsert = { _, to, _ ->
          inserted = true
          place = to
        },
      ),
    )

    dragThumbnail(1) { Offset(100f, 10_000f) }

    assertEquals(true, inserted)
    assertNotEquals(PhotoPlace(PhotoArea.BEFORE_START), place)
  }

  @Test
  fun photos_afterAMoveIsUndone_theMovedPhotoCanBeGrabbedAgain() {
    val before = (1L..3L).map { undatedItem(it) }
    // 3 枚目を終了後へ移した姿と、「一つ戻す」で戻した姿を行き来する。
    val after = before.map { if (it.id == uuid(3)) it.copy(area = PhotoArea.AFTER_END) else it }
    var photos by mutableStateOf(before)
    composeTestRule.setContent {
      PathlyAndroidTheme {
        TrackDetailScreen(track = createSampleTrack(), onBackClick = mockOnBackClick, stops = listOf(sampleStop(name = "カフェ")), photos = TrackPhotosUi(photos = photos), mapContent = {})
      }
    }

    repeat(2) {
      photos = after
      composeTestRule.waitForIdle()
      photos = before
      composeTestRule.waitForIdle()
      composeTestRule.onAllNodesWithTag("photoThumbnail")[2].performTouchInput { longClick() }
      composeTestRule.onNodeWithText("1件選択中").assertIsDisplayed()
      composeTestRule.onNodeWithText("やめる").performClick()
    }
  }

  @Test
  fun photos_longPress_doesNotMoveThePhoto() = assertLongPressKeepsThePhoto((1L..6L).map { undatedItem(it) }, index = 5)

  @Test
  fun photos_longPressAtAStop_doesNotMoveThePhoto() = assertLongPressKeepsThePhoto((1L..4L).map { undatedItem(it).copy(area = PhotoArea.AT_STOP, stopId = uuid(1)) }, index = 3)

  // 掴んでいる間も、離して選択の帯に替わった後も、写真は同じ場所にある。
  private fun assertLongPressKeepsThePhoto(photos: List<PhotoItem>, index: Int) {
    setPhotoContent(TrackPhotosUi(photos = photos))
    fun thumbnail() = composeTestRule.onAllNodesWithTag("photoThumbnail")[index]
    val before = thumbnail().fetchSemanticsNode().boundsInRoot

    thumbnail().performTouchInput {
      down(center)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
      move()
    }
    composeTestRule.waitForIdle()

    assertEquals("掴んでいる間", before.top, thumbnail().fetchSemanticsNode().boundsInRoot.top, 1f)
    val ghost = composeTestRule.onNodeWithTag("photoDragGhost").fetchSemanticsNode().boundsInRoot
    assertTrue("持ち上げは少しだけ: $before / $ghost", before.top - ghost.top in 0f..before.height / 4 && ghost.left == before.left)

    thumbnail().performTouchInput { up() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("1件選択中").assertIsDisplayed()
    assertEquals("選んだ後", before.top, thumbnail().fetchSemanticsNode().boundsInRoot.top, 1f)
  }

  @Test
  fun photos_onlyUnknownTime_haveTheMovableMark() {
    // 開始前の 3 枚のうち、1 枚目だけ撮影日時がある。
    setPhotoContent(TrackPhotosUi(photos = beforeStartPhotos()))

    composeTestRule.onAllNodesWithTag("photoMovable", useUnmergedTree = true).assertCountEquals(2)
  }

  @Test
  fun photos_placing_screenReaderClickOnAFrameOrStopRow_places() {
    val inserted = mutableListOf<PhotoPlace?>()
    setPhotoContent(TrackPhotosUi(photos = listOf(undatedItem(7)), onInsert = { _, place, _ -> inserted += place }))
    fun startPlacing() {
      composeTestRule.onNodeWithTag("photoThumbnail").performTouchInput { longClick() }
      composeTestRule.onNodeWithText("場所を変える").performClick()
    }

    startPlacing()
    composeTestRule.onNodeWithTag("photoDrop:beforeStart").performSemanticsAction(SemanticsActions.OnClick)
    startPlacing()
    composeTestRule.onNodeWithText("カフェ").performSemanticsAction(SemanticsActions.OnClick)

    assertEquals(listOf(PhotoPlace(PhotoArea.BEFORE_START), PhotoPlace(PhotoArea.AT_STOP, uuid(1))), inserted)
  }

  @Test
  fun photos_drag_insertsBeforeDatedPhoto() {
    var inserted: Triple<List<Uuid>, PhotoPlace?, PhotoInsertion>? = null
    setPhotoContent(TrackPhotosUi(photos = beforeStartPhotos(), onInsert = { ids, place, insertion -> inserted = Triple(ids, place, insertion) }))

    dragThumbnail(2) {
      val first = composeTestRule.onAllNodesWithTag("photoThumbnail")[0].fetchSemanticsNode().boundsInRoot
      Offset(first.left + first.width / 4, first.center.y)
    }

    assertEquals(Triple(listOf(uuid(3)), PhotoPlace(PhotoArea.BEFORE_START), PhotoInsertion(uuid(1), listOf(uuid(3), uuid(2)))), inserted)
    composeTestRule.onNodeWithText("1件選択中").assertDoesNotExist()
  }

  @Test
  fun photos_drag_ontoStopRow_movesUnderTheStop() {
    var inserted: Pair<List<Uuid>, PhotoPlace?>? = null
    setPhotoContent(TrackPhotosUi(photos = beforeStartPhotos(), onInsert = { ids, place, _ -> inserted = ids to place }))

    dragThumbnail(1) { composeTestRule.onNodeWithText("カフェ").fetchSemanticsNode().boundsInRoot.center }

    assertEquals(listOf(uuid(2)) to PhotoPlace(PhotoArea.AT_STOP, uuid(1)), inserted)
  }

  @Test
  fun photos_longPress_selectsThenPlacesByTappingAFrame() {
    var inserted: Pair<List<Uuid>, PhotoPlace?>? = null
    setPhotoContent(TrackPhotosUi(photos = (1L..3L).map { undatedItem(it) }, onInsert = { ids, place, _ -> inserted = ids to place }))

    composeTestRule.onAllNodesWithTag("photoThumbnail")[0].performTouchInput { longClick() }
    composeTestRule.onNodeWithText("1件選択中").assertIsDisplayed()
    composeTestRule.onAllNodesWithTag("photoThumbnail")[2].performClick()
    composeTestRule.onNodeWithText("場所を変える").performClick()
    composeTestRule.onNodeWithText("写真 2件の置き先をタップ").assertIsDisplayed()
    composeTestRule.onNodeWithTag("photoDrop:beforeStart").performClick()

    assertEquals(listOf(uuid(1), uuid(3)) to PhotoPlace(PhotoArea.BEFORE_START), inserted)
    composeTestRule.onNodeWithText("写真 2件の置き先をタップ").assertDoesNotExist()
  }

  @Test
  fun photos_viewer_placesUnknownTimeByTappingAStopRow() {
    var inserted: Pair<List<Uuid>, PhotoPlace?>? = null
    setPhotoContent(TrackPhotosUi(photos = listOf(undatedItem(7)), onInsert = { ids, place, _ -> inserted = ids to place }))

    composeTestRule.onNodeWithTag("photoThumbnail").performClick()
    composeTestRule.onNodeWithText("表示する場所を変える").performClick()
    composeTestRule.onNodeWithTag("photoViewer").assertDoesNotExist()
    composeTestRule.onNodeWithText("カフェ").performClick()

    assertEquals(listOf(uuid(7)) to PhotoPlace(PhotoArea.AT_STOP, uuid(1)), inserted)
  }

  @Test
  fun photos_placing_tapOnTheLeftHalfOfAPhoto_insertsBeforeIt() {
    var inserted: PhotoInsertion? = null
    setPhotoContent(TrackPhotosUi(photos = beforeStartPhotos(), onInsert = { _, _, insertion -> inserted = insertion }))

    composeTestRule.onAllNodesWithTag("photoThumbnail")[2].performTouchInput { longClick() }
    composeTestRule.onNodeWithText("場所を変える").performClick()
    composeTestRule.onAllNodesWithTag("photoThumbnail")[0].performTouchInput { click(Offset(width / 4f, height / 2f)) }

    assertEquals(PhotoInsertion(uuid(1), listOf(uuid(3), uuid(2))), inserted)
  }

  @Test
  fun photos_rowMenu_addsWithThatStop() {
    var stop: Uuid? = null
    val candidate = GalleryPhoto("content://none/1", Instant.ofEpochMilli(1640995260000L))
    setPhotoContent(TrackPhotosUi(candidates = PhotoCandidates(PhotoAccess.ALL, listOf(candidate)), onAdd = { _, stopId -> stop = stopId }))

    composeTestRule.onNodeWithContentDescription("操作").performClick()
    composeTestRule.onNodeWithText("写真を追加").performClick()
    composeTestRule.onNodeWithTag("photoCandidate").performClick()
    composeTestRule.onNodeWithText("1件を追加").performClick()

    assertEquals(uuid(1), stop)
  }

  private fun sampleStop(
    placeId: Uuid = uuid(1),
    name: String? = null,
    id: Uuid = uuid(1),
  ): StopView {
    val place = PlaceView(
      id = placeId,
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
    )
    return StopView(
      id = id,
      place = place,
      trackId = uuid(123),
      arrivalTime = Date(1640995200000L),
      departureTime = Date(1640995200000L + 300000L),
    )
  }

  private fun createSampleTrack(
    id: Uuid = uuid(123),
    isActive: Boolean = false,
  ): TrackView {
    val startTime = Date(1640995200000L)
    return TrackView(
      id = id,
      startTime = startTime,
      endTime = if (isActive) null else Date(1640998800000L),
      isActive = isActive,
      points = createSamplePoints(5),
      createdAt = startTime,
      updatedAt = Date(1640998800000L),
    )
  }

  private fun createSamplePoints(count: Int): List<GpsPoint> = (1..count).map { index ->
    GpsPoint(
      id = index.toLong(),
      trackId = uuid(1),
      latitude = 35.6762 + (index * 0.001),
      longitude = 139.6503 + (index * 0.001),
      altitude = null,
      accuracy = 10f,
      speed = null,
      bearing = null,
      timestamp = Date(1640995200000L + index * 60000), // 1分間隔
      createdAt = Date(),
    )
  }
}
