package com.pathly.presentation.plans

import androidx.lifecycle.SavedStateHandle
import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.gateway.WeatherForecasts
import com.pathly.domain.place.Priority
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.PlanCompletePrompt
import com.pathly.domain.query.PlanCompletionCheck
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanHistoryLog
import com.pathly.domain.query.PlanItemView
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanQueries
import com.pathly.domain.query.PlanTrackLink
import com.pathly.domain.query.PlanVersion
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.query.StoredPlanDraft
import com.pathly.domain.query.TrackQueries
import com.pathly.domain.query.TrackStart
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.TrackVisit
import com.pathly.domain.query.toContent
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.PlanCompletionUseCase
import com.pathly.domain.usecase.PlanEditUseCase
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/** 計画の詳細から新しい場所を登録して足す（→ docs/specs/plans.md の「場所を足す」）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanDetailViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val planRepository = mockk<PlanQueries>(relaxed = true)
  private val planEdit = mockk<PlanEditUseCase>(relaxed = true)
  private val useCase = mockk<PlaceEditUseCase>(relaxed = true)
  private val placeQueries = mockk<PlaceQueries>(relaxed = true)
  private val placeSearch = mockk<PlaceSearch>(relaxed = true)
  private val trackQueries = mockk<TrackQueries>(relaxed = true)
  private val stopQueries = mockk<StopQueries>(relaxed = true)
  private val liveStop = MutableStateFlow<StopView?>(null)

  // 「完了にしますか？」の判定（テストごとに返すものを決める。既定は聞かない）。
  private val completion = mockk<PlanCompletionUseCase>(relaxed = true).also {
    coEvery { it.before(any(), any()) } returns null
    coEvery { it.checkOnSave(any(), any(), any()) } returns null
  }
  private val recordingQueries = mockk<RecordingQueries>(relaxed = true).also { every { it.observeCurrentStop() } returns liveStop }

  // 経路・立ち寄り・手の結び付き（DB の購読）。
  private val trackStarts = MutableStateFlow<List<TrackStart>>(emptyList())
  private val visits = MutableStateFlow<List<TrackVisit>>(emptyList())
  private val links = MutableStateFlow<List<PlanTrackLink>>(emptyList())
  private val datedPlans = MutableStateFlow<List<PlanView>>(emptyList())
  private val savedPlanFlow = MutableStateFlow<PlanView?>(null)
  private val savedDetailFlow = MutableStateFlow<PlanDetail?>(null)
  private val tracks = MutableStateFlow<List<TrackView>>(emptyList())

  // 場所の一覧（DB の購読）。登録した直後はまだ入っていない。
  private val places = MutableStateFlow<Map<Uuid, PlanPlace>>(emptyMap())
  private val newPlace = PlanPlace(placeId = uuid(9), name = "新しい店", latitude = 35.0, longitude = 139.0)
  private val nearby = RegisteredPlace(placeId = uuid(5), name = "隣の店", latitude = 35.0, longitude = 139.0)

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    every { planRepository.observePlanPlaces() } returns places
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, null, 3, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadDraft(any(), any()) } returns null
    every { planRepository.observeTrackStarts() } returns trackStarts
    every { planRepository.observeTrackVisits() } returns visits
    every { planRepository.observePlanTracks(any()) } returns links
    every { planRepository.observeDatedPlans() } returns datedPlans
    every { planRepository.observePlan(any()) } returns savedPlanFlow
    every { planRepository.observePlanDetail(any()) } returns savedDetailFlow
    every { planRepository.observeTrackPlans() } returns MutableStateFlow(emptyMap())
    every { trackQueries.observeTracks() } returns tracks
    every { stopQueries.observeStopsOfTrack(any()) } returns MutableStateFlow(emptyList())
    every { trackQueries.observeActiveTrack() } returns MutableStateFlow(null)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private val weatherForecasts = mockk<WeatherForecasts>(relaxed = true)

  private fun viewModel(
    handle: SavedStateHandle = SavedStateHandle(mapOf(PlanDetailViewModel.ARG_PLAN_ID to uuid(1).toString())),
  ) = PlanDetailViewModel(
    planRepository,
    planEdit,
    handle,
    useCase,
    placeQueries,
    placeSearch,
    trackQueries,
    stopQueries,
    recordingQueries,
    // 線の読み込みもテストのディスパッチャーで走らせる（Dispatchers.Default だと、テストが終わった後に
    // Main へ戻ろうとして次のテストを落とす）。
    testDispatcher,
    completion,
    weatherForecasts,
  )

  private fun registerReturns(result: PlaceEditUseCase.RegisterResult) {
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns result
  }

  private fun PlanDetailViewModel.register() = placeAdding.placeEdit.registerPlaceWithNearbyCheck(35.0, 139.0, "新しい店", true, Priority.MEDIUM, false, null, null)

  private val PlanDetailViewModel.addedPlaces: List<Pair<Uuid, Int>>
    get() = (state.value as PlanDetailState.Loaded).edit.detail.items.mapNotNull { item -> item.place?.let { it.placeId to item.dayIndex } }

  private fun TestScope.events(viewModel: PlanDetailViewModel): List<PlanDetailEvent> {
    val events = mutableListOf<PlanDetailEvent>()
    backgroundScope.launch(testDispatcher) { viewModel.events.collect { events += it } }
    return events
  }

  @Test
  fun `登録した場所が場所の一覧に入るのを待って、選んだ日の末尾に足す`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    val viewModel = viewModel()
    val events = events(viewModel)
    advanceUntilIdle()

    viewModel.placeAdding.prepareRegister(2)
    viewModel.register()
    // 時間を進めると待つのが時間切れになるので、今動けるものだけ動かす。
    runCurrent()
    assertTrue("一覧に入るまでは足さない", viewModel.addedPlaces.isEmpty())

    places.value = mapOf(uuid(9) to newPlace)
    runCurrent()

    assertEquals(listOf(uuid(9) to 2), viewModel.addedPlaces)
    assertTrue(PlanDetailEvent.PlaceAdded(2) in events)
    assertTrue(PlanDetailEvent.Message("2日目に足しました") in events)
    assertTrue("保存するまで計画には入らない（下書き）", (viewModel.state.value as PlanDetailState.Loaded).edit.canSave)
  }

  @Test
  fun `施設の名前が後から入ったら、足した行の名前も変わる`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    // 登録した直後は施設の名前がまだ無い（緯度経度で出る）。
    places.value = mapOf(uuid(9) to newPlace.copy(name = "35.00000, 139.00000"))
    val viewModel = viewModel()
    advanceUntilIdle()
    viewModel.placeAdding.prepareRegister(1)
    viewModel.register()
    runCurrent()

    places.value = mapOf(uuid(9) to newPlace)
    runCurrent()

    val edit = (viewModel.state.value as PlanDetailState.Loaded).edit
    assertEquals("新しい店", edit.detail.items.single().place?.name)
  }

  @Test
  fun `近くの登録済みの場所を使うと、その場所を足す`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    places.value = mapOf(uuid(5) to PlanPlace(uuid(5), "隣の店", 35.0, 139.0))
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.placeAdding.prepareRegister(1)
    viewModel.register()
    advanceUntilIdle()
    viewModel.placeAdding.placeEdit.confirmNearbyLink()
    advanceUntilIdle()

    assertEquals(listOf(uuid(5) to 1), viewModel.addedPlaces)
  }

  @Test
  fun `地図に見えている場所は近接確認で確かめない`() = runTest(testDispatcher) {
    var shown: ((RegisteredPlace) -> Boolean)? = null
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } answers {
      @Suppress("UNCHECKED_CAST")
      shown = args[8] as (RegisteredPlace) -> Boolean
      PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false)
    }
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.placeAdding.setPlacesShownOnMap(setOf(uuid(5)))
    viewModel.register()
    advanceUntilIdle()

    assertTrue(shown!!(nearby))
    assertTrue(!shown!!(nearby.copy(placeId = uuid(6))))
  }

  @Test
  fun `場所が一覧に入らなければ足せなかったと知らせる`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    val viewModel = viewModel()
    val events = events(viewModel)
    advanceUntilIdle()

    viewModel.placeAdding.prepareRegister(1)
    viewModel.register()
    advanceTimeBy(6_000)
    advanceUntilIdle()

    assertTrue(viewModel.addedPlaces.isEmpty())
    assertTrue(PlanDetailEvent.Failed("場所は登録しましたが、計画に足せませんでした") in events)
  }

  @Test
  fun `続けて登録しても、それぞれ押したときの日に足す`() = runTest(testDispatcher) {
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returnsMany listOf(
      PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false),
      PlaceEditUseCase.RegisterResult.Registered(uuid(5), alreadyExisted = false),
    )
    places.value = mapOf(uuid(9) to newPlace, uuid(5) to PlanPlace(uuid(5), "隣の店", 35.0, 139.0))
    val viewModel = viewModel()
    advanceUntilIdle()

    // 1 つ目の結果が届く前に 2 つ目を押す。
    viewModel.placeAdding.prepareRegister(2)
    viewModel.register()
    viewModel.placeAdding.prepareRegister(3)
    viewModel.register()
    advanceUntilIdle()

    assertEquals(listOf(uuid(9) to 2, uuid(5) to 3), viewModel.addedPlaces)
  }

  @Test
  fun `近接確認を閉じたら、その日は次の登録に使わない`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    places.value = mapOf(uuid(9) to newPlace)
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.placeAdding.prepareRegister(2)
    viewModel.register()
    advanceUntilIdle()
    viewModel.placeAdding.placeEdit.dismissNearbyPrompt()

    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    viewModel.placeAdding.prepareRegister(3)
    viewModel.register()
    advanceUntilIdle()

    assertEquals(listOf(uuid(9) to 3), viewModel.addedPlaces)
  }

  @Test
  fun `足す日を決めずに登録したものは足さない`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(uuid(9), alreadyExisted = false))
    places.value = mapOf(uuid(9) to newPlace)
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.register()
    advanceUntilIdle()

    assertTrue(viewModel.addedPlaces.isEmpty())
  }

  @Test
  fun visited_comesFromTheSavedLinks() = runTest(testDispatcher) {
    trackStarts.value = listOf(TrackStart(uuid(20), Date(0), isActive = false), TrackStart(uuid(21), Date(0), isActive = true))
    tracks.value = listOf(gpsTrack(uuid(20), Date(0)), gpsTrack(uuid(21), Date(0)))
    visits.value = listOf(TrackVisit(uuid(20), uuid(7)), TrackVisit(uuid(21), uuid(8)), TrackVisit(uuid(22), uuid(9)))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()
    assertEquals(emptySet<Uuid>(), vm.actuals.state.value.visitedPlaceIds)

    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START), PlanTrackLink(uuid(21), uuid(1), PlanTrackSource.MANUAL))
    advanceUntilIdle()

    val state = vm.actuals.state.value
    assertEquals("結び付いた経路の立ち寄りだけ", setOf(uuid(7), uuid(8)), state.visitedPlaceIds)
    assertEquals(uuid(21), state.recordingTrackId)
    assertEquals(setOf(PlanTrackSource.START, PlanTrackSource.MANUAL), state.linked.map { it.source }.toSet())
  }

  @Test
  fun changingDates_asksToUnlinkTracksOutside_andUnlinksThemOnSave() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planEdit.savePlan(any(), any(), any(), any()) } returns uuid(1)
    val onDay = Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())
    tracks.value = listOf(gpsTrack(uuid(20), onDay))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    assertEquals("同じ日なら外にならない", emptyList<Uuid>(), vm.tracksOutside(day, 1).map { it.id })
    assertEquals(listOf(uuid(20)), vm.tracksOutside(day.plusDays(7), 1).map { it.id })
    assertEquals("日付なしなら聞かない", emptyList<Uuid>(), vm.tracksOutside(null, 1).map { it.id })

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    advanceUntilIdle()
    // 保存の前から見た目では外れる。外す予定にしたものは、もう聞かない（見えている結び付きだけを聞く）。
    assertEquals(emptyList<Uuid>(), vm.actuals.state.value.linked.map { it.track.id })
    assertEquals(emptyList<Uuid>(), vm.tracksOutside(day.plusDays(7), 1).map { it.id })

    vm.save()
    advanceUntilIdle()
    coVerify { planEdit.savePlan(any(), any(), any(), setOf(uuid(20))) }
  }

  @Test
  fun unlinkChoice_isKeptInTheDraft_andAppliedWhenSavedFromTheDraft() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    val saved = PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadPlan(uuid(1)) } returns saved
    coEvery { planEdit.saveDraft(any(), any(), any(), any()) } returns uuid(5)
    coEvery { planEdit.savePlan(any(), any(), any(), any()) } returns uuid(1)
    tracks.value = listOf(gpsTrack(uuid(20), Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    // 「外す」を選んで下書きに残すと、下書きにも外す経路が入る。
    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    vm.saveDraft()
    advanceUntilIdle()
    coVerify { planEdit.saveDraft(any(), any(), any(), setOf(uuid(20))) }

    // 下書きから開き直して保存すると外れる。
    coEvery { planRepository.loadDraft(uuid(1), any()) } returns StoredPlanDraft(uuid(5), saved.copy(plan = saved.plan.copy(startDate = day.plusDays(7))), Date(0), setOf(uuid(20)))
    val reopened = viewModel()
    advanceUntilIdle()
    reopened.save()
    advanceUntilIdle()
    coVerify { planEdit.savePlan(any(), any(), any(), setOf(uuid(20))) }
  }

  @Test
  fun hiddenTracks_comeBack_whenTheChoiceIsUndone() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planEdit.savePlan(any(), any(), any(), any()) } returns uuid(1)
    tracks.value = listOf(gpsTrack(uuid(20), Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    advanceUntilIdle()
    assertEquals(0, vm.actuals.state.value.linked.size)

    // 一つ戻せば、外す予定も無くなって見える。
    vm.undo()
    advanceUntilIdle()
    assertEquals(listOf(uuid(20)), vm.actuals.state.value.linked.map { it.track.id })

    // 外す予定のものを結び付け直したら、保存しても外さない。
    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    advanceUntilIdle()
    vm.setTrackLinked(uuid(20), linked = true)
    vm.save()
    advanceUntilIdle()
    coVerify { planEdit.savePlan(any(), any(), any(), emptySet()) }
  }

  @Test
  fun choosingToUnlink_withoutChangingTheDates_canBeSaved_andAsksOnLeave() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planEdit.savePlan(any(), any(), any(), any()) } returns uuid(1)
    // 最初から計画の日付の外にある経路（手動で結び付けた前の週の経路）。
    tracks.value = listOf(gpsTrack(uuid(20), Date.from(day.minusDays(7).atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.MANUAL))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()
    assertEquals(listOf(uuid(20)), vm.tracksOutside(day, 1).map { it.id })

    // 日付は変えずに「外す」だけを選んで決める。
    vm.setDates(day, 1, unlinkOutside = true)
    advanceUntilIdle()
    val edit = (vm.state.value as PlanDetailState.Loaded).edit
    assertTrue("保存を押せる", edit.canSave)
    assertTrue("戻るときに聞く", edit.hasUnsavedChanges)

    vm.save()
    advanceUntilIdle()
    coVerify { planEdit.savePlan(any(), any(), any(), setOf(uuid(20))) }
  }

  @Test
  fun keepingTracksOutside_doesNotUnlink() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planEdit.savePlan(any(), any(), any(), any()) } returns uuid(1)
    tracks.value = listOf(gpsTrack(uuid(20), Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.MANUAL))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = false)
    vm.save()
    advanceUntilIdle()

    coVerify { planEdit.savePlan(any(), any(), any(), emptySet()) }
  }

  @Test
  fun saving_isRefused_whenTheDatesOverlapAnotherMultiDayPlan() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    datedPlans.value = listOf(PlanView(uuid(2), "京都旅行", null, day.plusDays(1), 3, Date(0), Date(0)))
    val vm = viewModel()
    advanceUntilIdle()

    assertEquals("京都旅行", vm.status.overlappingPlan(day, 3)?.title)
    assertEquals("最後の日に始まるのはよい", null, vm.status.overlappingPlan(day, 2))
    assertEquals("日帰りはよい", null, vm.status.overlappingPlan(day.plusDays(2), 1))

    vm.setDates(day, 3)
    vm.save()
    advanceUntilIdle()
    coVerify(exactly = 0) { planEdit.savePlan(any(), any(), any(), any()) }
  }

  @Test
  fun cancelledPlans_doNotBlockTheDates() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    datedPlans.value = listOf(PlanView(uuid(2), "京都旅行", null, day.plusDays(1), 3, Date(0), Date(0), status = PlanStatus.CANCELLED))
    val vm = viewModel()
    advanceUntilIdle()

    assertEquals("中止の計画とは重ならない", null, vm.status.overlappingPlan(day, 3))
  }

  @Test
  fun statusActions_writeAtOnce_andUndoingACancelThatWouldOverlap_isRefused() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    val cancelled = PlanView(uuid(1), "鎌倉", null, day, 3, Date(0), Date(0), status = PlanStatus.CANCELLED)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(cancelled, emptyList())
    val vm = viewModel()
    backgroundScope.launch { vm.status.savedPlan.collect {} }
    advanceUntilIdle()

    vm.status.setStatus(PlanStatus.DONE)
    advanceUntilIdle()
    coVerify { planEdit.setStatus(uuid(1), PlanStatus.DONE) }

    savedPlanFlow.value = cancelled
    datedPlans.value = listOf(PlanView(uuid(2), "京都旅行", null, day.plusDays(1), 3, Date(0), Date(0)))
    advanceUntilIdle()
    assertEquals("京都旅行", vm.status.cancelUndoOverlap()?.title)
    vm.status.undoStatus()
    advanceUntilIdle()
    coVerify(exactly = 0) { planEdit.undoStatus(any()) }

    // 重ならなければ取り消せる。
    datedPlans.value = emptyList()
    advanceUntilIdle()
    assertEquals(null, vm.status.cancelUndoOverlap())
    vm.status.undoStatus()
    advanceUntilIdle()
    coVerify { planEdit.undoStatus(uuid(1)) }
  }

  @Test
  fun setTrackLinked_waitsForSave_andShowsAtOnce() = runTest(testDispatcher) {
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    tracks.value = listOf(gpsTrack(uuid(30), Date(0)), gpsTrack(uuid(31), Date(0)))
    links.value = listOf(PlanTrackLink(uuid(31), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setTrackLinked(uuid(30), linked = true)
    advanceUntilIdle()
    vm.setTrackLinked(uuid(31), linked = false)
    advanceUntilIdle()

    // 保存までは書かない。見た目には入る（結び付ける予定は手の結び付き）。
    coVerify(exactly = 0) { planEdit.linkTrack(any(), any(), any()) }
    assertEquals(listOf(uuid(30) to PlanTrackSource.MANUAL), vm.actuals.state.value.linked.map { it.track.id to it.source })
    assertTrue("保存を押せる", vm.edit.canSave)
    assertTrue("戻るときに聞く", vm.edit.hasUnsavedChanges)

    val event = async { vm.events.first() }
    runCurrent()
    vm.save()
    advanceUntilIdle()
    coVerify { planEdit.savePlan(any(), any(), any(), setOf(uuid(31)), setOf(uuid(30))) }
    // 保存しても画面に残り、一言を出す。結び付きの予定は保存済みになって消える。
    assertEquals(PlanDetailEvent.Message("保存しました"), event.await())
    assertEquals(emptySet<Uuid>(), vm.edit.linkTrackIds)
    assertFalse(vm.edit.hasUnsavedChanges)
  }

  @Test
  fun pressingSaveTwice_savesOnce() = runTest(testDispatcher) {
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.save()
    vm.save()
    advanceUntilIdle()

    coVerify(exactly = 1) { planEdit.savePlan(any(), any(), any(), any(), any()) }
  }

  @Test
  fun whileSaving_editsAreNotAccepted_andTheButtonSaysSaving() = runTest(testDispatcher) {
    val written = CompletableDeferred<Uuid>()
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } coAnswers { written.await() }
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.save()
    advanceUntilIdle()
    assertTrue(vm.edit.isSaving)
    // 書いている間の編集は受け付けない（書き終えると保存した中身で作り直すので）。
    vm.addMemo(1, "書いている間のメモ", null, null)
    assertEquals(listOf<String?>("昼食"), vm.titles)

    written.complete(uuid(1))
    advanceUntilIdle()
    assertFalse(vm.edit.isSaving)
  }

  @Test
  fun whenSavingFails_theDraftIsKept_andCanBeSavedAgain() = runTest(testDispatcher) {
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } throws IllegalStateException("書けなかった")
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.save()
    advanceUntilIdle()

    assertFalse(vm.edit.isSaving)
    assertEquals(listOf<String?>("昼食"), vm.titles)
    assertTrue(vm.edit.canSave)
  }

  @Test
  fun linkingAnAlreadyLinkedTrack_changesNothing() = runTest(testDispatcher) {
    tracks.value = listOf(gpsTrack(uuid(20), Date(0)))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setTrackLinked(uuid(20), linked = true)
    vm.setTrackLinked(uuid(21), linked = false)

    assertEquals(emptySet<Uuid>(), vm.edit.linkTrackIds)
    assertEquals(emptySet<Uuid>(), vm.edit.unlinkTrackIds)
    assertFalse(vm.edit.canUndo)
  }

  @Test
  fun aNewPlan_canLinkTracks_andTheyAreSavedWithThePlan() = runTest(testDispatcher) {
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(2)
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    tracks.value = listOf(gpsTrack(uuid(30), Date(0)))
    val vm = PlanDetailViewModel(planRepository, planEdit, SavedStateHandle(), useCase, placeQueries, placeSearch, trackQueries, stopQueries, recordingQueries, testDispatcher, completion, weatherForecasts)
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setTrackLinked(uuid(30), linked = true)
    advanceUntilIdle()
    assertEquals(listOf(uuid(30)), vm.actuals.state.value.linked.map { it.track.id })
    assertTrue(vm.edit.canSave)

    // 下書きにも残る。
    vm.saveDraft()
    advanceUntilIdle()
    // 新しい計画の下書きの id は、画面が書く前に振る。
    coVerify { planEdit.saveDraft(isNull(inverse = true), any(), any(), emptySet(), setOf(uuid(30))) }
    assertFalse(vm.edit.hasUnsavedChanges)

    vm.save()
    advanceUntilIdle()
    coVerify { planEdit.savePlan(any(), any(), uuid(5), emptySet(), setOf(uuid(30))) }
  }

  @Test
  fun linksInADraft_areRestored() = runTest(testDispatcher) {
    val saved = PlanDetail(PlanView(uuid(1), "鎌倉", null, null, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadDraft(uuid(1), any()) } returns StoredPlanDraft(uuid(5), saved, Date(0), unlinkTrackIds = emptySet(), linkTrackIds = setOf(uuid(30)))
    tracks.value = listOf(gpsTrack(uuid(30), Date(0)))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    assertEquals(listOf(uuid(30)), vm.actuals.state.value.linked.map { it.track.id })
    assertTrue("下書きから開いたら保存できる", vm.edit.canSave)
    assertFalse("下書きと同じなら戻るときに聞かない", vm.edit.hasUnsavedChanges)
  }

  private val PlanDetailViewModel.edit: PlanEditState get() = (state.value as PlanDetailState.Loaded).edit

  private val PlanDetailViewModel.titles: List<String?> get() = edit.detail.items.map { it.title }

  @Test
  fun undoAndRedo_stepThroughEachOperation_andANewOperationDropsTheRedo() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()
    assertFalse(vm.edit.canUndo)

    vm.addMemo(1, "昼食", null, null)
    vm.addMemo(1, "お茶", null, null)
    val tea = vm.edit.detail.items.last().id
    vm.removeItem(tea)
    assertEquals(listOf("昼食"), vm.titles)
    assertTrue(vm.edit.showsEditActions)

    vm.undo()
    assertEquals(listOf("昼食", "お茶"), vm.titles)
    vm.undo()
    vm.undo()
    assertEquals(emptyList<String?>(), vm.titles)
    assertFalse(vm.edit.canUndo)
    // 開いたときの中身に戻れば、保存も戻るときの確認も要らない（戻す・進めるは押せるので行は出たまま）。
    assertFalse(vm.edit.canSave)
    assertFalse(vm.edit.hasUnsavedChanges)
    assertTrue(vm.edit.showsEditActions)

    vm.redo()
    assertEquals(listOf("昼食"), vm.titles)
    vm.updateTitle("鎌倉と江の島")
    assertFalse("新しい操作で進める先は捨てる", vm.edit.canRedo)
    vm.undo()
    assertEquals("鎌倉", vm.edit.detail.plan.title)
    assertEquals(listOf("昼食"), vm.titles)
  }

  /** 名前のダイアログ 1 回・メモのダイアログ 1 回を、それぞれ 1 つの操作として戻す（→ docs/specs/plans.md の「一つ戻す・進める」）。 */
  @Test
  fun titleAndNote_areUndoneOneAtATime() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()

    vm.updateNote("  紅葉が見頃  ")
    assertEquals("紅葉が見頃", vm.edit.detail.plan.note)
    vm.updateTitle("鎌倉と江の島")

    vm.undo()
    assertEquals("鎌倉", vm.edit.detail.plan.title)
    assertEquals("紅葉が見頃", vm.edit.detail.plan.note)
    vm.undo()
    assertEquals(null, vm.edit.detail.plan.note)
    assertFalse(vm.edit.canUndo)

    // 空で決めればメモを消す。
    vm.redo()
    vm.updateNote(" ")
    assertEquals(null, vm.edit.detail.plan.note)
  }

  @Test
  fun operationsThatChangeNothing_areNotCounted() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()

    vm.updateTitle("鎌倉")
    vm.updateNote(null)
    vm.removeItem(uuid(99))
    vm.setDates(null, 3)

    assertFalse(vm.edit.canUndo)
    assertFalse(vm.edit.showsEditActions)
  }

  @Test
  fun datesAndTheUnlinkChoice_areUndoneTogether_andRelinkingIsUndoneToo() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    tracks.value = listOf(gpsTrack(uuid(20), Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    assertEquals(setOf(uuid(20)), vm.edit.unlinkTrackIds)
    vm.undo()
    assertEquals(day, vm.edit.detail.plan.startDate)
    assertEquals(emptySet<Uuid>(), vm.edit.unlinkTrackIds)

    // 進めてから結び付け直すのも 1 つの操作（戻すと外す予定に戻る）。
    vm.redo()
    advanceUntilIdle()
    vm.setTrackLinked(uuid(20), linked = true)
    assertEquals(emptySet<Uuid>(), vm.edit.unlinkTrackIds)
    vm.undo()
    assertEquals(setOf(uuid(20)), vm.edit.unlinkTrackIds)
    vm.redo()
    assertEquals(day.plusDays(7), vm.edit.detail.plan.startDate)
    assertEquals(emptySet<Uuid>(), vm.edit.unlinkTrackIds)
  }

  @Test
  fun relinkingAfterUndoingTheUnlinkChoice_isNothing_soRedoStillWorks() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(PlanView(uuid(1), "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    tracks.value = listOf(gpsTrack(uuid(20), Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(uuid(20), uuid(1), PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    vm.undo()
    advanceUntilIdle()
    // 戻した後はもう結び付いて見えているので、結び付けても何も変わらない（進める先も残る）。
    vm.setTrackLinked(uuid(20), linked = true)
    assertTrue(vm.edit.canRedo)
    vm.redo()

    assertEquals(day.plusDays(7), vm.edit.detail.plan.startDate)
    assertEquals(setOf(uuid(20)), vm.edit.unlinkTrackIds)
  }

  @Test
  fun savingADraft_keepsTheHistory_andSavedPlansCanSaveDrafts() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    assertFalse("保存済みの計画でも、変えるまでは行を出さない", vm.edit.showsEditActions)

    vm.addMemo(1, "昼食", null, null)
    assertTrue(vm.edit.showsEditActions)
    val events = events(vm)
    runCurrent()
    vm.saveDraft()
    advanceUntilIdle()
    assertTrue(vm.edit.canUndo)
    assertEquals("下書きでは画面を離れない", listOf<PlanDetailEvent>(PlanDetailEvent.Message("下書きに残しました")), events)
    coVerify { planEdit.saveDraft(any(), any(), any(), emptySet(), emptySet()) }
  }

  @Test
  fun undo_keepsPlaceNamesUpToDate_andResetsADayThatIsGone() = runTest(testDispatcher) {
    places.value = mapOf(uuid(9) to newPlace.copy(name = "35.0, 139.0"))
    val vm = viewModel()
    backgroundScope.launch { vm.places.collect {} }
    advanceUntilIdle()

    vm.addPlaces(1, listOf(uuid(9)))
    vm.setDates(null, 4)
    vm.selectDay(4)
    // 名前は後から入る（操作に数えない）。
    places.value = mapOf(uuid(9) to newPlace)
    advanceUntilIdle()

    vm.undo()
    assertEquals(null, vm.selectedDay.value)
    vm.undo()
    vm.redo()
    assertEquals("新しい店", vm.edit.detail.items.single().place?.name)
  }

  @Test
  fun `この版から編集するで、版の中身を保存していない変更として読み込み、もう無い場所の行は外す`() = runTest(testDispatcher) {
    places.value = mapOf(uuid(10) to PlanPlace(uuid(10), "今の名前", 35.1, 139.1))
    val version = PlanDetail(
      PlanView(uuid(1), "前の鎌倉", "前のメモ", LocalDate.of(2026, 12, 1), 2, Date(0), Date(0)),
      listOf(
        PlanItemView(uuid(1), uuid(1), 1, 0, PlanPlace(uuid(10), "前の名前", 35.0, 139.0), null, null, 600, 60),
        PlanItemView(uuid(2), uuid(1), 2, 0, PlanPlace(uuid(99), "消した場所", 35.0, 139.0), null, null, null, null),
        PlanItemView(uuid(3), uuid(1), 2, 1, null, "昼ごはん", null, 720, null),
      ),
    )
    coEvery { planRepository.loadHistory(uuid(1)) } returns PlanHistoryLog(versions = listOf(PlanVersion(uuid(7), Date(0), null, version)))
    val vm = viewModel()
    advanceUntilIdle()
    assertFalse(vm.history.hasEditsToReplace)

    vm.history.load()
    advanceUntilIdle()
    vm.history.editFromVersion(uuid(7))
    advanceUntilIdle()

    val detail = vm.edit.detail
    assertEquals("前の鎌倉", detail.plan.title)
    assertEquals(2, detail.plan.dayCount)
    assertEquals(listOf("今の名前", "昼ごはん"), detail.items.map { it.label })
    assertTrue("新しい行として id を振り直す", detail.items.none { it.id in setOf(uuid(1), uuid(2), uuid(3)) })
    assertTrue(vm.edit.canSave)
    assertTrue(vm.history.hasEditsToReplace)
    assertEquals("版を読み込みました（もう無い場所の行 1 件は外しました）", vm.history.pendingMessage.value)
    vm.history.consumePendingMessage()
    assertEquals(null, vm.history.pendingMessage.value)

    // 一つ戻すで、読み込む前に戻る。
    vm.undo()
    assertEquals("鎌倉", vm.edit.detail.plan.title)
  }

  private val completePrompt = PlanCompletePrompt(uuid(1), "鎌倉", placeCount = 0, visitedCount = 0, unvisitedNames = emptyList())

  @Test
  fun saving_comparesTheConditionsBeforeAndAfter_andAsksWhenANewOneIsMet() = runTest(testDispatcher) {
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    val before = PlanCompletionCheck(allVisited = false, lastDay = null, today = LocalDate.now())
    coEvery { completion.before(uuid(1), any()) } returns before
    coEvery { completion.checkOnSave(uuid(1), before, any()) } returns completePrompt
    val vm = viewModel()
    advanceUntilIdle()

    // 保存の前の条件を取ってから保存し、前と比べて新しく当たれば聞く（比べ方は PlanCompletionTest）。
    vm.updateTitle("鎌倉散歩")
    vm.updateNote("メモ")
    vm.save()
    advanceUntilIdle()
    assertEquals(completePrompt, vm.status.completionPrompt.value)
    coVerifyOrder {
      completion.before(uuid(1), any())
      planEdit.savePlan(any(), any(), any(), any(), any())
      completion.checkOnSave(uuid(1), before, any())
    }

    // 「まだ続ける」（もう聞かないに付けない）なら何も書かない。
    vm.status.answerCompletion(complete = false, stopAsking = false)
    advanceUntilIdle()
    assertEquals(null, vm.status.completionPrompt.value)
    coVerify(exactly = 0) { completion.answer(any(), any(), any()) }

    // 「もう聞かない」に付けて「まだ続ける」。
    vm.updateTitle("鎌倉")
    vm.save()
    advanceUntilIdle()
    vm.status.answerCompletion(complete = false, stopAsking = true)
    advanceUntilIdle()
    assertEquals(null, vm.status.completionPrompt.value)
    coVerify { completion.answer(uuid(1), complete = false, stopAsking = true) }
  }

  @Test
  fun saving_doesNotAsk_whenNothingNewIsMet() = runTest(testDispatcher) {
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    val vm = viewModel()
    advanceUntilIdle()

    // 新しく当たった条件が無ければ聞かない。
    vm.setDates(null, 2)
    vm.save()
    advanceUntilIdle()
    assertEquals(null, vm.status.completionPrompt.value)
  }

  @Test
  fun completionBanner_showsTheMetCondition_ofTheSavedTravelingPlan() = runTest(testDispatcher) {
    val place = PlanPlace(uuid(5), "鶴岡八幡宮", 35.0, 139.0)
    val item = PlanItemView(uuid(10), uuid(1), 1, 0, place, null, null, null, null)
    val traveling = PlanView(uuid(1), "鎌倉", null, LocalDate.now().plusDays(2), 3, Date(0), Date(0), status = PlanStatus.TRAVELING)
    coEvery { planRepository.loadPlan(uuid(1)) } returns PlanDetail(traveling, listOf(item))
    savedPlanFlow.value = traveling
    links.value = listOf(PlanTrackLink(trackId = uuid(7), planId = uuid(1), source = PlanTrackSource.START))
    trackStarts.value = listOf(TrackStart(uuid(7), Date(), isActive = false))
    val vm = viewModel()
    backgroundScope.launch { vm.status.completionBanner.collect {} }
    advanceUntilIdle()
    assertEquals("旅行の途中で場所が残っていれば出さない", null, vm.status.completionBanner.value)

    visits.value = listOf(TrackVisit(uuid(7), uuid(5)))
    advanceUntilIdle()
    assertEquals("計画した場所にすべて行きました", vm.status.completionBanner.value)

    // 記録中は出さない。
    trackStarts.value = listOf(TrackStart(uuid(7), Date(), isActive = true))
    advanceUntilIdle()
    assertEquals(null, vm.status.completionBanner.value)

    // 完了にしたら出さない。
    trackStarts.value = listOf(TrackStart(uuid(7), Date(), isActive = false))
    savedPlanFlow.value = traveling.copy(status = PlanStatus.DONE)
    advanceUntilIdle()
    assertEquals(null, vm.status.completionBanner.value)
  }

  private fun gpsTrack(id: Uuid, start: Date) = TrackView(id = id, startTime = start, endTime = start, isActive = false, createdAt = start, updatedAt = start)

  // ---- ほかの画面で場所を消した・まとめた（→ docs/specs/plans.md の「計画で使っている場所」） ----

  private val placeA = PlanPlace(uuid(40), "A", 35.0, 139.0)
  private val placeB = PlanPlace(uuid(41), "B", 35.0, 139.0)
  private fun placeRow(id: Uuid, place: PlanPlace, position: Int) = PlanItemView(id, uuid(1), 1, position, place, null, null, null, null)
  private val savedAB = PlanDetail(PlanView(uuid(1), "鎌倉", null, null, 1, Date(0), Date(0)), listOf(placeRow(uuid(50), placeA, 0), placeRow(uuid(51), placeB, 1)))
  private val savedB = savedAB.copy(items = listOf(placeRow(uuid(51), placeB, 0)))

  @Test
  fun placeDeletedOutside_withoutEdits_dropsTheRowQuietly() = runTest(testDispatcher) {
    coEvery { planRepository.loadPlan(uuid(1)) } returns savedAB
    val vm = viewModel()
    advanceUntilIdle()

    savedDetailFlow.value = savedAB
    advanceUntilIdle()
    savedDetailFlow.value = savedB
    advanceUntilIdle()

    val edit = (vm.state.value as PlanDetailState.Loaded).edit
    assertEquals(listOf(uuid(51)), edit.detail.items.map { it.id })
    assertFalse(edit.canSave)
    assertEquals(null, vm.returnMessage.value)
  }

  @Test
  fun placeDeletedOutside_whileEditing_dropsTheRow_tellsIt_andSavesWithoutIt() = runTest(testDispatcher) {
    coEvery { planRepository.loadPlan(uuid(1)) } returns savedAB
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    val vm = viewModel()
    advanceUntilIdle()
    savedDetailFlow.value = savedAB
    vm.updateTitle("鎌倉と江の島")
    advanceUntilIdle()

    savedDetailFlow.value = savedB
    advanceUntilIdle()
    // 戻しても、消えた場所の行は戻らない。
    vm.undo()
    vm.redo()
    vm.save()
    advanceUntilIdle()

    // 画面が裏にあっても消えないよう、戻ったときに出す一言として残る。
    assertEquals(PlanDetailViewModel.OUTSIDE_CHANGE_MESSAGE, vm.returnMessage.value)
    coVerify { planEdit.savePlan(any(), match { d -> d.title == "鎌倉と江の島" && d.items.map { it.id } == listOf(uuid(51)) }, any(), any(), any()) }
  }

  @Test
  fun placeMergedOutside_whileEditing_repointsTheRow() = runTest(testDispatcher) {
    coEvery { planRepository.loadPlan(uuid(1)) } returns savedAB
    val vm = viewModel()
    advanceUntilIdle()
    savedDetailFlow.value = savedAB
    vm.updateTitle("鎌倉と江の島")
    advanceUntilIdle()

    // A を B にまとめた（A の行は B を指す）。
    savedDetailFlow.value = savedAB.copy(items = listOf(placeRow(uuid(50), placeB, 0), placeRow(uuid(51), placeB, 1)))
    advanceUntilIdle()

    val edit = (vm.state.value as PlanDetailState.Loaded).edit
    assertEquals(listOf(placeB.placeId, placeB.placeId), edit.detail.items.map { it.place?.placeId })
    assertEquals("鎌倉と江の島", edit.detail.plan.title)
  }

  // ↓ 画面が隠れたら黙って下書きに残す（→ docs/specs/plans.md の「保存と下書き」・#421）。

  @Test
  fun hiddenWithChanges_keepsADraftQuietly_andKeepsTheHistory() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    val events = events(vm)
    runCurrent()

    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    coVerify(exactly = 1) { planEdit.saveDraft(null, any(), any(), emptySet(), emptySet()) }
    assertEquals("黙って残す", emptyList<PlanDetailEvent>(), events)
    assertEquals(uuid(5), vm.edit.draftId)
    assertFalse("残した後は戻るときに聞かない", vm.edit.hasUnsavedChanges)
    assertTrue("一つ戻すの控えは消さない", vm.edit.canUndo)

    // 続けて隠れても、変えていなければもう書かない。
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    coVerify(exactly = 1) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
  }

  @Test
  fun hiddenWithoutChanges_writesNoDraft() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()

    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    coVerify(exactly = 0) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
  }

  @Test
  fun back_withChanges_keepsADraftWithoutAsking_andLeavesWithTheNotice() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    // 一言を受けるのは backgroundScope の収集なので、それも回す。
    runCurrent()
    // 閉じる途中で隠れても、もう書かない。
    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    coVerify(exactly = 1) { planEdit.saveDraft(null, any(), any(), emptySet(), emptySet()) }
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.DraftKept("鎌倉", uuid(5), uuid(1), before = null)), events)
  }

  @Test
  fun backAfterTheHiddenDraft_showsTheNoticeToo_butNotAfterTheDraftButton() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    // タブで移って（隠れて残す）、戻ってきてそのまま戻る。
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    runCurrent()

    coVerify(exactly = 1) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.DraftKept("鎌倉", uuid(5), uuid(1), before = null)), events)

    // 「下書き」を押して自分で残した後は、そのまま戻っても出さない。
    val other = viewModel()
    advanceUntilIdle()
    other.addMemo(1, "夕食", null, null)
    other.saveDraft()
    advanceUntilIdle()
    val otherEvents = events(other)
    runCurrent()
    other.back()
    advanceUntilIdle()
    runCurrent()
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.Leave), otherEvents)
  }

  /** 戻るまでに変えた分だけを捨てられるように、変える前の下書きを添える（タブで移って残した分も今回の変更）。 */
  @Test
  fun back_carriesTheDraftBeforeThisEdit_evenAfterAHiddenDraft() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    // 「下書き」で残した中身（結び付ける予定も）が戻り先。
    vm.addMemo(1, "昼食", null, null)
    vm.setTrackLinked(uuid(30), true)
    vm.saveDraft()
    advanceUntilIdle()
    val kept = vm.edit.current

    vm.addMemo(1, "夕食", null, null)
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    vm.addMemo(1, "夜食", null, null)
    val events = events(vm)
    runCurrent()
    vm.back()
    advanceUntilIdle()
    runCurrent()

    assertEquals(setOf(uuid(30)), kept.linkTrackIds)
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.DraftKept("鎌倉", uuid(5), uuid(1), kept)), events)
  }

  @Test
  fun back_fromAnOpenedDraft_carriesTheDraftAsOpened() = runTest(testDispatcher) {
    val opened = PlanDetail(PlanView(uuid(1), "鎌倉の下書き", null, null, 3, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadDraft(any(), any()) } returns StoredPlanDraft(uuid(5), opened, Date(0), linkTrackIds = setOf(uuid(30)))
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    runCurrent()

    val before = PlanEditSnapshot(opened.toContent(), emptySet(), setOf(uuid(30)))
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.DraftKept("鎌倉の下書き", uuid(5), uuid(1), before)), events)
  }

  /** 保存すると下書きは無くなるので、その後に変えた分を捨てたら保存済みの中身に戻る（保存の前の下書きへは戻さない）。 */
  @Test
  fun back_afterSaving_carriesNoDraft() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    vm.saveDraft()
    advanceUntilIdle()
    vm.addMemo(1, "夕食", null, null)
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    vm.save()
    advanceUntilIdle()
    vm.addMemo(1, "夜食", null, null)
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    runCurrent()

    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.DraftKept("鎌倉", uuid(5), uuid(1), before = null)), events)
  }

  @Test
  fun back_afterUndoingWhatWasKeptQuietly_removesThatDraft() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    vm.undo()
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    runCurrent()

    coVerify(exactly = 1) { planEdit.deleteDraft(uuid(5)) }
    coVerify(exactly = 1) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.Leave), events)
  }

  @Test
  fun back_afterUndoingToTheEarlierDraft_putsThatDraftBackWithoutTheNotice() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    vm.saveDraft()
    advanceUntilIdle()
    val kept = vm.edit.current.content
    vm.addMemo(1, "夕食", null, null)
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    vm.undo()
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    runCurrent()

    coVerify(exactly = 0) { planEdit.deleteDraft(any()) }
    coVerify(exactly = 2) { planEdit.saveDraft(any(), any(), kept, any(), any()) }
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.Leave), events)
  }

  /** 離れる合図を受ける画面がいなかった（書いている間に画面を回した）ら、また見えたときに編集と戻るを続けられる。 */
  @Test
  fun shownAgainAfterTheLeaveSignalWasLost_canLeaveAndKeepDrafts() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    vm.back()
    advanceUntilIdle()

    vm.shown()
    vm.addMemo(1, "夕食", null, null)
    val events = events(vm)
    runCurrent()
    vm.back()
    advanceUntilIdle()
    runCurrent()

    coVerify(exactly = 2) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.DraftKept("鎌倉", uuid(5), uuid(1), before = null)), events)
  }

  /** 新しい計画の下書きの id は書き終える前に控える（書けなければ控えも戻す）。 */
  @Test
  fun hiddenNewPlan_remembersTheDraftIdBeforeItIsWritten() = runTest(testDispatcher) {
    val written = CompletableDeferred<Uuid>()
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } coAnswers { written.await() }
    val handle = SavedStateHandle(mapOf(PlanDetailViewModel.ARG_PLAN_ID to Uuid.NIL.toString()))
    val vm = viewModel(handle)
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.keepDraftWhenHidden()
    runCurrent()
    val remembered = Uuid.parse(handle.get<String>(PlanDetailViewModel.ARG_DRAFT_ID)!!)
    coVerify { planEdit.saveDraft(remembered, any(), any(), any(), any()) }

    written.completeExceptionally(IllegalStateException("disk"))
    advanceUntilIdle()
    assertEquals(null, handle.get<String>(PlanDetailViewModel.ARG_DRAFT_ID))
  }

  @Test
  fun back_withoutChanges_leavesWithoutADraft() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    // 一言を受けるのは backgroundScope の収集なので、それも回す。
    runCurrent()

    coVerify(exactly = 0) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.Leave), events)
  }

  @Test
  fun back_whenTheDraftCannotBeKept_staysWithTheChanges() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } throws IllegalStateException("disk")
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    val events = events(vm)
    runCurrent()

    vm.back()
    advanceUntilIdle()
    // 一言を受けるのは backgroundScope の収集なので、それも回す。
    runCurrent()

    assertEquals(listOf<PlanDetailEvent>(PlanDetailEvent.Failed("下書きに残せませんでした")), events)
    assertTrue(vm.edit.hasUnsavedChanges)
  }

  @Test
  fun pressingBackTwice_leavesOnce() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    val events = events(vm)
    runCurrent()

    vm.back()
    vm.back()
    advanceUntilIdle()
    runCurrent()

    coVerify(exactly = 1) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
    assertEquals(1, events.size)
  }

  // ↓ 同じ計画をこの画面の上やほかのタブで開いて変えてから戻った（計画 → 場所詳細 → 同じ計画。#380）。

  private fun storedDraft(title: String, updatedAt: Long, draftId: Int = 5) = StoredPlanDraft(uuid(draftId), PlanDetail(PlanView(uuid(1), title, null, null, 3, Date(0), Date(0)), emptyList()), Date(updatedAt))

  @Test
  fun returning_afterTheDraftWasRewrittenElsewhere_reloadsIt() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.updateTitle("この画面で変えた")
    coEvery { planRepository.loadDraft(uuid(1), uuid(5)) } returns storedDraft("この画面で変えた", 10)
    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    // ほかで変わっていなければ、一つ戻すもそのまま。
    vm.shown()
    advanceUntilIdle()
    assertTrue(vm.edit.canUndo)

    vm.keepDraftWhenHidden()
    coEvery { planRepository.loadDraft(uuid(1), uuid(5)) } returns storedDraft("上の画面で変えた", 20)
    vm.shown()
    advanceUntilIdle()

    assertEquals("上の画面で変えた", vm.edit.detail.plan.title)
    assertFalse("読み直した中身は書いてあるものと同じ", vm.edit.hasUnsavedChanges)
  }

  @Test
  fun returning_afterItWasSavedElsewhere_showsTheSavedPlan_withoutTheOutsideMessage() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    // 上の画面で保存した（下書きは消え、保存済みの中身が変わる）。
    val saved = PlanDetail(PlanView(uuid(1), "保存した", null, null, 3, Date(0), Date(1)), listOf(PlanItemView(uuid(31), uuid(1), 1, 0, null, "夕食", null, null, null)))
    coEvery { planRepository.loadPlan(uuid(1)) } returns saved
    savedDetailFlow.value = saved
    advanceUntilIdle()
    vm.shown()
    advanceUntilIdle()

    assertEquals("保存した", vm.edit.detail.plan.title)
    assertEquals(null, vm.edit.draftId)
    assertEquals("場所を消した・まとめたのではない", null, vm.returnMessage.value)
  }

  @Test
  fun returning_afterTheDatesWereSavedElsewhere_dropsTheRedoWithTheOldDates() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()
    vm.updateTitle("変えた")
    vm.undo()
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    val saved = PlanDetail(PlanView(uuid(1), "鎌倉", null, LocalDate.of(2026, 12, 30), 2, Date(0), Date(1)), emptyList())
    coEvery { planRepository.loadPlan(uuid(1)) } returns saved
    savedDetailFlow.value = saved
    advanceUntilIdle()

    vm.shown()
    advanceUntilIdle()

    assertFalse("前の日付へ進めない", vm.edit.canRedo)
    assertEquals(LocalDate.of(2026, 12, 30), vm.edit.detail.plan.startDate)
  }

  @Test
  fun hiddenDraft_whoseTimeCannotBeRead_isStillKept() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)
    coEvery { planRepository.loadDraft(any(), any()) } throws IllegalStateException("disk")

    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    assertEquals(uuid(5), vm.edit.draftId)
    assertEquals(null, vm.returnMessage.value)
  }

  @Test
  fun returning_afterThePlanWasDeletedElsewhere_leaves() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()
    vm.keepDraftWhenHidden()
    coEvery { planRepository.loadPlan(uuid(1)) } returns null

    vm.shown()
    advanceUntilIdle()

    assertEquals(PlanDetailState.Missing, vm.state.value)
  }

  @Test
  fun returning_afterTheHiddenDraftFailed_keepsTheChangesOnScreen() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } throws IllegalStateException("disk")
    val vm = viewModel()
    advanceUntilIdle()
    vm.updateTitle("変えた")
    vm.keepDraftWhenHidden()
    advanceUntilIdle()
    coEvery { planRepository.loadDraft(any(), any()) } returns storedDraft("上の画面で変えた", 20)

    vm.shown()
    advanceUntilIdle()

    assertEquals("変えた", vm.edit.detail.plan.title)
  }

  @Test
  fun hiddenAfterDeletingThePlan_writesNoDraft() = runTest(testDispatcher) {
    coEvery { planEdit.deletePlan(uuid(1)) } returns UndoToken(1)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.deletePlan()
    advanceUntilIdle()
    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    coVerify(exactly = 0) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
  }

  @Test
  fun savingWhileTheHiddenDraftIsBeingWritten_savesWithThatDraft() = runTest(testDispatcher) {
    val written = CompletableDeferred<Uuid>()
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } coAnswers { written.await() }
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } returns uuid(1)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.keepDraftWhenHidden()
    runCurrent()
    // 下書きを書き終える前に戻ってきて「保存」を押す。
    vm.save()
    runCurrent()
    coVerify(exactly = 0) { planEdit.savePlan(any(), any(), any(), any(), any()) }

    written.complete(uuid(5))
    advanceUntilIdle()

    coVerify { planEdit.savePlan(any(), any(), uuid(5), any(), any()) }
  }

  @Test
  fun hiddenDraftThatFails_isToldOnReturn() = runTest(testDispatcher) {
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } throws IllegalStateException("disk")
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.keepDraftWhenHidden()
    advanceUntilIdle()

    assertEquals("画面が裏にある間は events を受ける人がいないので、戻ったときに出す", PlanDetailViewModel.HIDDEN_DRAFT_FAILED, vm.returnMessage.value)
    assertTrue("変更は画面に残る", vm.edit.hasUnsavedChanges)
  }

  @Test
  fun hiddenWhileSaving_keepsADraftOnlyIfTheSaveFails() = runTest(testDispatcher) {
    val saving = CompletableDeferred<Uuid>()
    coEvery { planEdit.savePlan(any(), any(), any(), any(), any()) } coAnswers { saving.await() }
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } returns uuid(5)
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.save()
    runCurrent()
    vm.keepDraftWhenHidden()
    runCurrent()
    coVerify(exactly = 0) { planEdit.saveDraft(any(), any(), any(), any(), any()) }

    saving.completeExceptionally(IllegalStateException("disk"))
    advanceUntilIdle()

    coVerify(exactly = 1) { planEdit.saveDraft(any(), any(), any(), any(), any()) }
  }

  @Test
  fun discardingWhileTheHiddenDraftIsBeingWritten_deletesThatDraft() = runTest(testDispatcher) {
    val written = CompletableDeferred<Uuid>()
    coEvery { planEdit.saveDraft(any(), any(), any(), any(), any()) } coAnswers { written.await() }
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.keepDraftWhenHidden()
    runCurrent()
    // 下書きを書き終える前に戻ってきて「下書きを捨てる」を押す。
    vm.discardDraft()
    runCurrent()
    written.complete(uuid(5))
    advanceUntilIdle()

    coVerify { planEdit.deleteDraft(uuid(5)) }
    assertEquals(null, vm.edit.draftId)
    assertFalse(vm.edit.hasUnsavedChanges)
  }
}
