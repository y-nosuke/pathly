package com.pathly.presentation.tracking

import com.pathly.data.tracking.TrackingController
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackView
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.settings.MapPlaceFilter
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.AddManualStopUseCase
import com.pathly.domain.usecase.FinishedRecording
import com.pathly.domain.usecase.LiveStopUseCase
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.RecordingUseCase
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.domain.usecase.StopPlaceCandidatesUseCase
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/**
 * TrackingViewModel は TrackingController 越しにしか Android framework を触らないので、
 * Service・Context・権限チェックをモックせずに素の JVM テストで検証できる。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TrackingViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private val mockTrackQueries = mockk<TrackQueries>(relaxed = true)
  private val mockPlaceQueries = mockk<PlaceQueries>(relaxed = true).also {
    every { it.observeRegisteredPlaces() } returns MutableStateFlow(emptyList())
  }
  private val mockStopQueries = mockk<StopQueries>(relaxed = true)
  private val mockRecordingQueries = mockk<RecordingQueries>(relaxed = true).also {
    every { it.observeCurrentStop() } returns MutableStateFlow(null)
  }
  private val mockLiveStopUseCase = mockk<LiveStopUseCase>(relaxed = true)
  private val mockPlaceEditUseCase = mockk<PlaceEditUseCase>(relaxed = true)
  private val mockAddManualStopUseCase = mockk<AddManualStopUseCase>(relaxed = true)
  private val mockStopEditUseCase = mockk<StopEditUseCase>(relaxed = true)
  private val mockTrackEditUseCase = mockk<TrackEditUseCase>(relaxed = true)
  private val mockRecording = mockk<RecordingUseCase>(relaxed = true)
  private val mockPlaceSearch = mockk<PlaceSearch>(relaxed = true)
  private val mockAppSettings = mockk<AppSettings>(relaxed = true).also {
    every { it.showRegisteredPlaces(any()) } returns MutableStateFlow(false)
    every { it.mapPlaceFilter(any()) } returns MutableStateFlow(MapPlaceFilter())
  }

  /** 保存（確定）中かをテストから切り替えるための入口。 */
  private val finalizing = MutableStateFlow(false)

  /** 予期せぬ切断をテストから発火させるための入口。 */
  private val disconnects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  private val mockController = mockk<TrackingController>(relaxed = true).also {
    every { it.currentLocation } returns MutableStateFlow(null)
    every { it.locationCount } returns MutableStateFlow(0)
    every { it.isTracking } returns MutableStateFlow(false)
    every { it.unexpectedDisconnect } returns disconnects
    every { it.isFinalizing } returns finalizing
  }

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    coEvery { mockTrackQueries.loadActiveTrack() } returns null
    every { mockTrackQueries.observeActiveTrack() } returns flowOf(null)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): TrackingViewModel = TrackingViewModel(
    mockController,
    mockTrackQueries,
    mockPlaceQueries,
    mockk<PlanQueries>(relaxed = true),
    mockStopQueries,
    mockRecordingQueries,
    mockLiveStopUseCase,
    mockk<StopPlaceCandidatesUseCase>(relaxed = true),
    mockAppSettings,
    mockPlaceEditUseCase,
    mockk<ResolvePlaceNameUseCase>(),
    mockAddManualStopUseCase,
    mockStopEditUseCase,
    mockTrackEditUseCase,
    mockRecording,
    mockPlaceSearch,
  ).also { testDispatcher.scheduler.advanceUntilIdle() }

  @Test
  fun `権限の更新_権限false設定`() = runTest {
    val viewModel = createViewModel()

    viewModel.recording.updateLocationPermission(false)

    assertFalse("権限状態がfalse", viewModel.recording.state.value.hasLocationPermission)
  }

  @Test
  fun `権限の更新_権限true設定`() = runTest {
    val viewModel = createViewModel()

    viewModel.recording.updateLocationPermission(true)

    assertTrue("権限状態がtrue", viewModel.recording.state.value.hasLocationPermission)
  }

  @Test
  fun `削除の通知は出し終えたら消化する`() = runTest {
    val viewModel = createViewModel()

    viewModel.placeEdit.deletePlace(uuid(1))
    testDispatcher.scheduler.advanceUntilIdle()
    assertEquals("削除で通知が積まれる", 1, viewModel.placeEdit.deleteUndo.value.token)

    // 消化しないと、画面を離れて戻るたびに同じ通知が出てしまう（LaunchedEffect が作り直されるため）。
    viewModel.placeEdit.consumeDeleteUndo()

    assertEquals("消化すると出すものが無い状態に戻る", 0, viewModel.placeEdit.deleteUndo.value.token)
  }

  @Test
  fun `clearError_エラーメッセージクリア`() = runTest {
    val viewModel = createViewModel()

    viewModel.clearError()

    assertNull("エラーメッセージがクリア", viewModel.uiState.value.errorMessage)
  }

  @Test
  fun `記録の開始_開始できれば記録中になる`() = runTest {
    every { mockController.start() } returns null
    val viewModel = createViewModel()

    viewModel.recording.start()

    val state = viewModel.recording.state.value
    assertTrue("記録中になる", state.isTracking)
    assertNull("エラーは出ない", viewModel.uiState.value.errorMessage)
  }

  @Test
  fun `記録の開始_権限が無ければ記録中にせずエラーを出す`() = runTest {
    every { mockController.start() } returns TrackingController.StartFailure.MISSING_PERMISSION
    val viewModel = createViewModel()

    viewModel.recording.start()

    val state = viewModel.recording.state.value
    // 楽観的に記録中にすると「記録中なのに何も記録されない」状態になるため false のまま
    assertFalse("記録中にはならない", state.isTracking)
    assertEquals("位置情報の権限が必要です", viewModel.uiState.value.errorMessage)
  }

  @Test
  fun `記録の開始_位置情報がオフなら記録中にせず設定への導線を出す`() = runTest {
    every { mockController.start() } returns TrackingController.StartFailure.LOCATION_DISABLED
    val viewModel = createViewModel()

    viewModel.recording.start()

    val state = viewModel.recording.state.value
    assertFalse("記録中にはならない", state.isTracking)
    assertTrue("位置情報 OFF の案内（設定を開くボタン付き）を出す", state.isLocationDisabled)
    // 案内は専用のカードで出す。errorMessage に載せると他のエラーに上書きされる
    assertNull(viewModel.uiState.value.errorMessage)
  }

  @Test
  fun `中断記録の再開_位置情報がオフなら設定への導線を出す`() = runTest {
    every { mockController.resume(any()) } returns TrackingController.StartFailure.LOCATION_DISABLED
    val viewModel = createViewModel()
    // 予期せぬ切断のあと復帰しなかった → 中断された記録として再開を選べる状態にする
    coEvery { mockTrackQueries.loadActiveTrack() } returns activeTrack(id = uuid(9))
    every { mockController.reattach() } returns false
    disconnects.tryEmit(Unit)
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.recording.resume()

    verify { mockController.resume(uuid(9)) }
    assertFalse(viewModel.recording.state.value.isTracking)
    assertTrue(viewModel.recording.state.value.isLocationDisabled)
  }

  @Test
  fun `位置情報がオフなら前の失敗のメッセージを下ろす`() = runTest {
    every { mockController.start() } returns TrackingController.StartFailure.MISSING_PERMISSION
    val viewModel = createViewModel()
    viewModel.recording.start()

    every { mockController.start() } returns TrackingController.StartFailure.LOCATION_DISABLED
    viewModel.recording.start()

    assertNull("権限のメッセージが案内と並んで残らない", viewModel.uiState.value.errorMessage)
    assertTrue(viewModel.recording.state.value.isLocationDisabled)
  }

  @Test
  fun `位置情報の設定を開くはコントローラに任せる`() = runTest {
    val viewModel = createViewModel()

    viewModel.recording.openLocationSettings()

    verify { mockController.openLocationSettings() }
  }

  @Test
  fun `設定から戻って位置情報がオンなら案内を下ろす`() = runTest {
    every { mockController.start() } returns TrackingController.StartFailure.LOCATION_DISABLED
    val viewModel = createViewModel()
    viewModel.recording.start()

    every { mockController.isLocationEnabled() } returns true
    viewModel.recording.checkLocationEnabled()

    assertFalse(viewModel.recording.state.value.isLocationDisabled)
    assertFalse("自動では記録を始めない", viewModel.recording.state.value.isTracking)
  }

  @Test
  fun `設定から戻っても位置情報がオフなら案内を残す`() = runTest {
    every { mockController.start() } returns TrackingController.StartFailure.LOCATION_DISABLED
    val viewModel = createViewModel()
    viewModel.recording.start()

    every { mockController.isLocationEnabled() } returns false
    viewModel.recording.checkLocationEnabled()

    assertTrue(viewModel.recording.state.value.isLocationDisabled)
  }

  @Test
  fun `位置情報をオンにして開始できれば案内を下ろす`() = runTest {
    every { mockController.start() } returns TrackingController.StartFailure.LOCATION_DISABLED
    val viewModel = createViewModel()
    viewModel.recording.start()

    every { mockController.start() } returns null
    viewModel.recording.start()

    assertTrue(viewModel.recording.state.value.isTracking)
    assertFalse(viewModel.recording.state.value.isLocationDisabled)
  }

  @Test
  fun `記録の停止_コントローラへ停止を伝え状態を戻す`() = runTest {
    every { mockController.start() } returns null
    val viewModel = createViewModel()
    viewModel.recording.start()

    viewModel.recording.stop()

    verify { mockController.stop() }
    val state = viewModel.recording.state.value
    assertFalse("記録中でなくなる", state.isTracking)
    assertNull("現在地は消える", state.currentLocation)
  }

  private fun activeTrack(id: Uuid = uuid(1)) = TrackView(
    id = id,
    startTime = Date(),
    endTime = null,
    isActive = true,
    createdAt = Date(),
    updatedAt = Date(),
  )

  @Test
  fun `予期せぬ切断_記録中のトラックを閉じない`() = runTest {
    val viewModel = createViewModel()
    coEvery { mockTrackQueries.loadActiveTrack() } returns activeTrack()

    disconnects.tryEmit(Unit)
    testDispatcher.scheduler.advanceUntilIdle()

    // 閉じてしまうと START_STICKY による自己回復（再起動したサービスが続きを記録する）が
    // 成立しなくなるため、finishTrack は呼ばない。
    coVerify(exactly = 0) { mockRecording.finish(any(), any()) }
    assertNotNull("突き合わせが走ること", viewModel.uiState.value)
  }

  @Test
  fun `予期せぬ切断_サービスが復帰していれば記録中に戻る`() = runTest {
    val viewModel = createViewModel()
    coEvery { mockTrackQueries.loadActiveTrack() } returns activeTrack(id = uuid(7))
    every { mockController.reattach() } returns true

    disconnects.tryEmit(Unit)
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.recording.state.value
    assertTrue("記録中に戻る", state.isTracking)
    assertEquals(uuid(7), state.currentTrackId)
    assertNull("中断ダイアログは出さない", state.interruptedTrack)
  }

  @Test
  fun `予期せぬ切断_復帰しなければ中断として扱う`() = runTest {
    val viewModel = createViewModel()
    val track = activeTrack(id = uuid(9))
    coEvery { mockTrackQueries.loadActiveTrack() } returns track
    every { mockController.reattach() } returns false

    disconnects.tryEmit(Unit)
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.recording.state.value
    assertFalse("記録中ではない", state.isTracking)
    assertEquals("再開/完了をユーザーに選ばせる", track, state.interruptedTrack)
  }

  @Test
  fun `立ち寄り中_記録している経路のものだけ出す`() = runTest {
    val stays = MutableStateFlow<StopView?>(null)
    every { mockRecordingQueries.observeCurrentStop() } returns stays
    coEvery { mockTrackQueries.loadActiveTrack() } returns activeTrack(id = uuid(7))
    every { mockTrackQueries.observeActiveTrack() } returns flowOf(activeTrack(id = uuid(7)))
    every { mockController.reattach() } returns true
    val viewModel = createViewModel()

    stays.value = mockk<StopView> { every { trackId } returns uuid(7) }
    testDispatcher.scheduler.advanceUntilIdle()
    assertNotNull("記録中の経路の立ち寄り中は出す", viewModel.uiState.value.currentStop)

    stays.value = mockk<StopView> { every { trackId } returns uuid(3) }
    testDispatcher.scheduler.advanceUntilIdle()
    assertNull("ほかの経路（中断したまま残った経路）のものは出さない", viewModel.uiState.value.currentStop)
  }

  @Test
  fun `立ち寄り中_中断した経路のものは再開するまで出さない`() = runTest {
    every { mockRecordingQueries.observeCurrentStop() } returns MutableStateFlow(mockk<StopView> { every { trackId } returns uuid(9) })
    coEvery { mockTrackQueries.loadActiveTrack() } returns activeTrack(id = uuid(9))
    every { mockController.reattach() } returns false

    val viewModel = createViewModel()

    assertNotNull("中断として扱う", viewModel.recording.state.value.interruptedTrack)
    assertNull("立ち寄り中は出さない", viewModel.uiState.value.currentStop)
  }

  // ---- 保存（確定）の見え方 ----

  @Test
  fun `保存中はサービスの状態がそのまま画面に出る`() = runTest {
    val viewModel = createViewModel()
    assertFalse("初期は保存中ではない", viewModel.recording.state.value.isFinalizing)

    // 停止を受けたサービスが確定に入る。画面はローディングを出してバックを塞ぐ。
    finalizing.value = true
    testDispatcher.scheduler.advanceUntilIdle()
    assertTrue("保存中になる", viewModel.recording.state.value.isFinalizing)

    finalizing.value = false
    testDispatcher.scheduler.advanceUntilIdle()
    assertFalse("終われば戻る", viewModel.recording.state.value.isFinalizing)
  }

  @Test
  fun `中断記録を完了にするときも確定を通してから閉じ、完了の問いを渡す`() = runTest {
    val viewModel = createViewModel()
    val track = activeTrack(id = uuid(9))
    coEvery { mockTrackQueries.loadActiveTrack() } returns track
    every { mockController.reattach() } returns false
    disconnects.tryEmit(Unit)
    testDispatcher.scheduler.advanceUntilIdle()

    val prompt = mockk<PlanCompletePrompt>()
    coEvery { mockRecording.finish(TrackId(uuid(9)), any()) } returns FinishedRecording(TrackId(uuid(9)), prompt)
    var asked: PlanCompletePrompt? = null

    viewModel.recording.finishInterrupted { asked = it }
    testDispatcher.scheduler.advanceUntilIdle()

    // 確定と閉じるのは記録を終える手順が 1 つの書き込みで行う（素通しで閉じると、確定できていない経路が確定済みの顔で並ぶ）。
    coVerify { mockRecording.finish(TrackId(uuid(9)), any()) }
    assertEquals(prompt, asked)
    val state = viewModel.recording.state.value
    assertNull("中断ダイアログは閉じる", state.interruptedTrack)
    assertFalse("保存中の表示も戻る", state.isFinalizing)
  }

  // ---- 近接確認（もとは Composable 側の分岐だった） ----

  @Test
  fun `登録_近くに既存があれば確認待ちにする`() = runTest {
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery {
      mockPlaceEditUseCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.NearbyFound(nearby)
    val viewModel = createViewModel()

    viewModel.placeEdit.registerPlaceWithNearbyCheck(35.0, 139.0, "新しい場所", false, Priority.MEDIUM, false, null, null)
    testDispatcher.scheduler.advanceUntilIdle()

    val prompt = viewModel.placeEdit.nearbyRegisterPrompt.value
    assertEquals(nearby, prompt?.nearby)
    assertEquals("新しい場所", prompt?.name)
  }

  @Test
  fun `登録_近接確認で新規を選べば確認を閉じて強制的に新規登録する`() = runTest {
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery {
      mockPlaceEditUseCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.NearbyFound(nearby)
    coEvery {
      mockPlaceEditUseCase.register(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false)
    val viewModel = createViewModel()
    viewModel.placeEdit.registerPlaceWithNearbyCheck(35.0, 139.0, "新しい場所", true, Priority.HIGH, false, "メモ", null)
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.placeEdit.confirmNearbyNew()
    testDispatcher.scheduler.advanceUntilIdle()

    assertNull("確認は閉じる", viewModel.placeEdit.nearbyRegisterPrompt.value)
    // 座標同定せず必ず新しい場所を作る。
    coVerify { mockPlaceEditUseCase.register(35.0, 139.0, "新しい場所", true, Priority.HIGH, false, "メモ", null, true) }
  }

  @Test
  fun `登録_近接確認で紐付けを選べば既存の場所へ反映する`() = runTest {
    val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)
    coEvery {
      mockPlaceEditUseCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.NearbyFound(nearby)
    val viewModel = createViewModel()
    viewModel.placeEdit.registerPlaceWithNearbyCheck(35.0, 139.0, null, true, Priority.LOW, true, "メモ", null)
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.placeEdit.confirmNearbyLink()
    testDispatcher.scheduler.advanceUntilIdle()

    assertNull("確認は閉じる", viewModel.placeEdit.nearbyRegisterPrompt.value)
    coVerify { mockPlaceEditUseCase.linkToExisting(uuid(5), true, Priority.LOW, true, "メモ") }
  }

  @Test
  fun `登録_確認が不要なら即座に登録して結果を通知する`() = runTest {
    coEvery {
      mockPlaceEditUseCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false)
    val viewModel = createViewModel()

    viewModel.placeEdit.registerPlaceWithNearbyCheck(35.0, 139.0, "カフェ", false, Priority.MEDIUM, false, null, PickedFacility.Confirmed("gp-1", "カフェ"))
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertNull("確認は出さない", viewModel.placeEdit.nearbyRegisterPrompt.value)
    assertEquals("「カフェ」を登録しました", state.placeRegisteredMessage)
  }
}
