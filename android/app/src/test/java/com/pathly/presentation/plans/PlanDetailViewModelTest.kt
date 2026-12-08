package com.pathly.presentation.plans

import androidx.lifecycle.SavedStateHandle
import com.pathly.domain.model.GpsTrack
import com.pathly.domain.model.Plan
import com.pathly.domain.model.PlanCompletePrompt
import com.pathly.domain.model.PlanCompletionCheck
import com.pathly.domain.model.PlanDetail
import com.pathly.domain.model.PlanHistoryLog
import com.pathly.domain.model.PlanItem
import com.pathly.domain.model.PlanPlace
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanTrackLink
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.PlanVersion
import com.pathly.domain.model.Priority
import com.pathly.domain.model.RegisteredPlace
import com.pathly.domain.model.Stop
import com.pathly.domain.model.StoredPlanDraft
import com.pathly.domain.model.TrackStart
import com.pathly.domain.model.TrackVisit
import com.pathly.domain.repository.GpsTrackRepository
import com.pathly.domain.repository.LiveStopRepository
import com.pathly.domain.repository.PlaceSearchRepository
import com.pathly.domain.repository.PlanRepository
import com.pathly.domain.repository.StopRepository
import com.pathly.domain.repository.WishlistRepository
import com.pathly.domain.usecase.PlaceEditUseCase
import com.pathly.domain.usecase.PlanCompletionUseCase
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

/** 計画の詳細から新しい場所を登録して足す（→ docs/specs/plans.md の「場所を足す」）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanDetailViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val planRepository = mockk<PlanRepository>(relaxed = true)
  private val useCase = mockk<PlaceEditUseCase>(relaxed = true)
  private val wishlistRepository = mockk<WishlistRepository>(relaxed = true)
  private val placeSearchRepository = mockk<PlaceSearchRepository>(relaxed = true)
  private val gpsTrackRepository = mockk<GpsTrackRepository>(relaxed = true)
  private val stopRepository = mockk<StopRepository>(relaxed = true)
  private val liveStop = MutableStateFlow<Stop?>(null)

  // 「完了にしますか？」の判定（テストごとに返すものを決める。既定は聞かない）。
  private val completion = mockk<PlanCompletionUseCase>(relaxed = true).also {
    coEvery { it.before(any(), any()) } returns null
    coEvery { it.checkOnSave(any(), any(), any()) } returns null
  }
  private val liveStopRepository = mockk<LiveStopRepository>(relaxed = true).also { every { it.currentStop } returns liveStop }

  // 経路・立ち寄り・手の結び付き（DB の購読）。
  private val trackStarts = MutableStateFlow<List<TrackStart>>(emptyList())
  private val visits = MutableStateFlow<List<TrackVisit>>(emptyList())
  private val links = MutableStateFlow<List<PlanTrackLink>>(emptyList())
  private val datedPlans = MutableStateFlow<List<Plan>>(emptyList())
  private val savedPlanFlow = MutableStateFlow<Plan?>(null)
  private val tracks = MutableStateFlow<List<GpsTrack>>(emptyList())

  // 場所の一覧（DB の購読）。登録した直後はまだ入っていない。
  private val places = MutableStateFlow<Map<Long, PlanPlace>>(emptyMap())
  private val newPlace = PlanPlace(placeId = 9L, name = "新しい店", latitude = 35.0, longitude = 139.0)
  private val nearby = RegisteredPlace(placeId = 5L, name = "隣の店", latitude = 35.0, longitude = 139.0)

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    every { planRepository.observePlanPlaces() } returns places
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, null, 3, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadDraft(any(), any()) } returns null
    every { planRepository.observeTrackStarts() } returns trackStarts
    every { planRepository.observeTrackVisits() } returns visits
    every { planRepository.observePlanTracks(any()) } returns links
    every { planRepository.observeDatedPlans() } returns datedPlans
    every { planRepository.observePlan(any()) } returns savedPlanFlow
    every { planRepository.observeTrackPlans() } returns MutableStateFlow(emptyMap())
    every { gpsTrackRepository.getAllTracks() } returns tracks
    every { stopRepository.getStopsForTrack(any()) } returns MutableStateFlow(emptyList())
    every { gpsTrackRepository.getActiveTrackRealtime() } returns MutableStateFlow(null)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun viewModel() = PlanDetailViewModel(
    planRepository,
    SavedStateHandle(mapOf(PlanDetailViewModel.ARG_PLAN_ID to 1L)),
    useCase,
    wishlistRepository,
    placeSearchRepository,
    gpsTrackRepository,
    stopRepository,
    liveStopRepository,
    // 線の読み込みもテストのディスパッチャーで走らせる（Dispatchers.Default だと、テストが終わった後に
    // Main へ戻ろうとして次のテストを落とす）。
    testDispatcher,
    completion,
  )

  private fun registerReturns(result: PlaceEditUseCase.RegisterResult) {
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returns result
  }

  private fun PlanDetailViewModel.register() = placeEdit.registerPlaceWithNearbyCheck(35.0, 139.0, "新しい店", true, Priority.MEDIUM, false, null, null)

  private val PlanDetailViewModel.addedPlaces: List<Pair<Long, Int>>
    get() = (state.value as PlanDetailState.Loaded).edit.detail.items.mapNotNull { item -> item.place?.let { it.placeId to item.dayIndex } }

  private fun TestScope.events(viewModel: PlanDetailViewModel): List<PlanDetailEvent> {
    val events = mutableListOf<PlanDetailEvent>()
    backgroundScope.launch(testDispatcher) { viewModel.events.collect { events += it } }
    return events
  }

  @Test
  fun `登録した場所が場所の一覧に入るのを待って、選んだ日の末尾に足す`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false))
    val viewModel = viewModel()
    val events = events(viewModel)
    advanceUntilIdle()

    viewModel.prepareRegister(2)
    viewModel.register()
    // 時間を進めると待つのが時間切れになるので、今動けるものだけ動かす。
    runCurrent()
    assertTrue("一覧に入るまでは足さない", viewModel.addedPlaces.isEmpty())

    places.value = mapOf(9L to newPlace)
    runCurrent()

    assertEquals(listOf(9L to 2), viewModel.addedPlaces)
    assertTrue(PlanDetailEvent.PlaceAdded(2) in events)
    assertTrue(PlanDetailEvent.Message("2日目に足しました") in events)
    assertTrue("保存するまで計画には入らない（下書き）", (viewModel.state.value as PlanDetailState.Loaded).edit.canSave)
  }

  @Test
  fun `施設の名前が後から入ったら、足した行の名前も変わる`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false))
    // 登録した直後は施設の名前がまだ無い（緯度経度で出る）。
    places.value = mapOf(9L to newPlace.copy(name = "35.00000, 139.00000"))
    val viewModel = viewModel()
    advanceUntilIdle()
    viewModel.prepareRegister(1)
    viewModel.register()
    runCurrent()

    places.value = mapOf(9L to newPlace)
    runCurrent()

    val edit = (viewModel.state.value as PlanDetailState.Loaded).edit
    assertEquals("新しい店", edit.detail.items.single().place?.name)
  }

  @Test
  fun `近くの登録済みの場所を使うと、その場所を足す`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    places.value = mapOf(5L to PlanPlace(5L, "隣の店", 35.0, 139.0))
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.prepareRegister(1)
    viewModel.register()
    advanceUntilIdle()
    viewModel.placeEdit.confirmNearbyLink()
    advanceUntilIdle()

    assertEquals(listOf(5L to 1), viewModel.addedPlaces)
  }

  @Test
  fun `地図に見えている場所は近接確認で確かめない`() = runTest(testDispatcher) {
    var shown: ((RegisteredPlace) -> Boolean)? = null
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } answers {
      @Suppress("UNCHECKED_CAST")
      shown = args[8] as (RegisteredPlace) -> Boolean
      PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false)
    }
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.setPlacesShownOnMap(setOf(5L))
    viewModel.register()
    advanceUntilIdle()

    assertTrue(shown!!(nearby))
    assertTrue(!shown!!(nearby.copy(placeId = 6L)))
  }

  @Test
  fun `場所が一覧に入らなければ足せなかったと知らせる`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false))
    val viewModel = viewModel()
    val events = events(viewModel)
    advanceUntilIdle()

    viewModel.prepareRegister(1)
    viewModel.register()
    advanceTimeBy(6_000)
    advanceUntilIdle()

    assertTrue(viewModel.addedPlaces.isEmpty())
    assertTrue(PlanDetailEvent.Failed("場所は登録しましたが、計画に足せませんでした") in events)
  }

  @Test
  fun `続けて登録しても、それぞれ押したときの日に足す`() = runTest(testDispatcher) {
    coEvery {
      useCase.registerWithNearbyCheck(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
    } returnsMany listOf(
      PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false),
      PlaceEditUseCase.RegisterResult.Registered(5L, alreadyExisted = false),
    )
    places.value = mapOf(9L to newPlace, 5L to PlanPlace(5L, "隣の店", 35.0, 139.0))
    val viewModel = viewModel()
    advanceUntilIdle()

    // 1 つ目の結果が届く前に 2 つ目を押す。
    viewModel.prepareRegister(2)
    viewModel.register()
    viewModel.prepareRegister(3)
    viewModel.register()
    advanceUntilIdle()

    assertEquals(listOf(9L to 2, 5L to 3), viewModel.addedPlaces)
  }

  @Test
  fun `近接確認を閉じたら、その日は次の登録に使わない`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.NearbyFound(nearby))
    places.value = mapOf(9L to newPlace)
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.prepareRegister(2)
    viewModel.register()
    advanceUntilIdle()
    viewModel.placeEdit.dismissNearbyPrompt()

    registerReturns(PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false))
    viewModel.prepareRegister(3)
    viewModel.register()
    advanceUntilIdle()

    assertEquals(listOf(9L to 3), viewModel.addedPlaces)
  }

  @Test
  fun `足す日を決めずに登録したものは足さない`() = runTest(testDispatcher) {
    registerReturns(PlaceEditUseCase.RegisterResult.Registered(9L, alreadyExisted = false))
    places.value = mapOf(9L to newPlace)
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.register()
    advanceUntilIdle()

    assertTrue(viewModel.addedPlaces.isEmpty())
  }

  @Test
  fun visited_comesFromTheSavedLinks() = runTest(testDispatcher) {
    trackStarts.value = listOf(TrackStart(20L, Date(0), isActive = false), TrackStart(21L, Date(0), isActive = true))
    tracks.value = listOf(gpsTrack(20L, Date(0)), gpsTrack(21L, Date(0)))
    visits.value = listOf(TrackVisit(20L, 7L), TrackVisit(21L, 8L), TrackVisit(22L, 9L))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()
    assertEquals(emptySet<Long>(), vm.actuals.state.value.visitedPlaceIds)

    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START), PlanTrackLink(21L, 1L, PlanTrackSource.MANUAL))
    advanceUntilIdle()

    val state = vm.actuals.state.value
    assertEquals("結び付いた経路の立ち寄りだけ", setOf(7L, 8L), state.visitedPlaceIds)
    assertEquals(21L, state.recordingTrackId)
    assertEquals(setOf(PlanTrackSource.START, PlanTrackSource.MANUAL), state.linked.map { it.source }.toSet())
  }

  @Test
  fun changingDates_asksToUnlinkTracksOutside_andUnlinksThemOnSave() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.savePlan(any(), any(), any()) } returns 1L
    val onDay = Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())
    tracks.value = listOf(gpsTrack(20L, onDay))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    assertEquals("同じ日なら外にならない", emptyList<Long>(), vm.tracksOutside(day, 1).map { it.id })
    assertEquals(listOf(20L), vm.tracksOutside(day.plusDays(7), 1).map { it.id })
    assertEquals("日付なしなら聞かない", emptyList<Long>(), vm.tracksOutside(null, 1).map { it.id })

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    advanceUntilIdle()
    coVerify(exactly = 0) { planRepository.unlinkTrack(any(), any()) }
    // 保存の前から見た目では外れる。外す予定にしたものは、もう聞かない（見えている結び付きだけを聞く）。
    assertEquals(emptyList<Long>(), vm.actuals.state.value.linked.map { it.track.id })
    assertEquals(emptyList<Long>(), vm.tracksOutside(day.plusDays(7), 1).map { it.id })

    vm.save()
    advanceUntilIdle()
    coVerify { planRepository.savePlan(any(), any(), setOf(20L)) }
  }

  @Test
  fun unlinkChoice_isKeptInTheDraft_andAppliedWhenSavedFromTheDraft() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    val saved = PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadPlan(1L) } returns saved
    coEvery { planRepository.saveDraft(any(), any(), any()) } returns 5L
    coEvery { planRepository.savePlan(any(), any(), any()) } returns 1L
    tracks.value = listOf(gpsTrack(20L, Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    // 「外す」を選んで下書きに残すと、下書きにも外す経路が入る。
    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    vm.saveDraft()
    advanceUntilIdle()
    coVerify { planRepository.saveDraft(any(), any(), setOf(20L)) }
    coVerify(exactly = 0) { planRepository.unlinkTrack(any(), any()) }

    // 下書きから開き直して保存すると外れる。
    coEvery { planRepository.loadDraft(1L, any()) } returns StoredPlanDraft(5L, saved.copy(plan = saved.plan.copy(startDate = day.plusDays(7))), Date(0), setOf(20L))
    val reopened = viewModel()
    advanceUntilIdle()
    reopened.save()
    advanceUntilIdle()
    coVerify { planRepository.savePlan(any(), any(), setOf(20L)) }
  }

  @Test
  fun hiddenTracks_comeBack_whenTheChoiceIsUndone() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.savePlan(any(), any(), any()) } returns 1L
    tracks.value = listOf(gpsTrack(20L, Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    advanceUntilIdle()
    assertEquals(0, vm.actuals.state.value.linked.size)

    // 一つ戻せば、外す予定も無くなって見える。
    vm.undo()
    advanceUntilIdle()
    assertEquals(listOf(20L), vm.actuals.state.value.linked.map { it.track.id })

    // 外す予定のものを結び付け直したら、保存しても外さない。
    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    advanceUntilIdle()
    vm.setTrackLinked(20L, linked = true)
    vm.save()
    advanceUntilIdle()
    coVerify { planRepository.savePlan(any(), any(), emptySet()) }
  }

  @Test
  fun choosingToUnlink_withoutChangingTheDates_canBeSaved_andAsksOnLeave() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.savePlan(any(), any(), any()) } returns 1L
    // 最初から計画の日付の外にある経路（手動で結び付けた前の週の経路）。
    tracks.value = listOf(gpsTrack(20L, Date.from(day.minusDays(7).atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.MANUAL))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()
    assertEquals(listOf(20L), vm.tracksOutside(day, 1).map { it.id })

    // 日付は変えずに「外す」だけを選んで決める。
    vm.setDates(day, 1, unlinkOutside = true)
    advanceUntilIdle()
    val edit = (vm.state.value as PlanDetailState.Loaded).edit
    assertTrue("保存を押せる", edit.canSave)
    assertTrue("戻るときに聞く", edit.hasUnsavedChanges)

    vm.save()
    advanceUntilIdle()
    coVerify { planRepository.savePlan(any(), any(), setOf(20L)) }
  }

  @Test
  fun keepingTracksOutside_doesNotUnlink() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.savePlan(any(), any(), any()) } returns 1L
    tracks.value = listOf(gpsTrack(20L, Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.MANUAL))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = false)
    vm.save()
    advanceUntilIdle()

    coVerify { planRepository.savePlan(any(), any(), emptySet()) }
  }

  @Test
  fun saving_isRefused_whenTheDatesOverlapAnotherMultiDayPlan() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    datedPlans.value = listOf(Plan(2L, "京都旅行", null, day.plusDays(1), 3, Date(0), Date(0)))
    val vm = viewModel()
    advanceUntilIdle()

    assertEquals("京都旅行", vm.overlappingPlan(day, 3)?.title)
    assertEquals("最後の日に始まるのはよい", null, vm.overlappingPlan(day, 2))
    assertEquals("日帰りはよい", null, vm.overlappingPlan(day.plusDays(2), 1))

    vm.setDates(day, 3)
    vm.save()
    advanceUntilIdle()
    coVerify(exactly = 0) { planRepository.savePlan(any(), any(), any()) }
  }

  @Test
  fun cancelledPlans_doNotBlockTheDates() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    datedPlans.value = listOf(Plan(2L, "京都旅行", null, day.plusDays(1), 3, Date(0), Date(0), status = PlanStatus.CANCELLED))
    val vm = viewModel()
    advanceUntilIdle()

    assertEquals("中止の計画とは重ならない", null, vm.overlappingPlan(day, 3))
  }

  @Test
  fun statusActions_writeAtOnce_andUndoingACancelThatWouldOverlap_isRefused() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    val cancelled = Plan(1L, "鎌倉", null, day, 3, Date(0), Date(0), status = PlanStatus.CANCELLED)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(cancelled, emptyList())
    val vm = viewModel()
    backgroundScope.launch { vm.savedPlan.collect {} }
    advanceUntilIdle()

    vm.setStatus(PlanStatus.DONE)
    advanceUntilIdle()
    coVerify { planRepository.setPlanStatus(1L, PlanStatus.DONE) }

    savedPlanFlow.value = cancelled
    datedPlans.value = listOf(Plan(2L, "京都旅行", null, day.plusDays(1), 3, Date(0), Date(0)))
    advanceUntilIdle()
    assertEquals("京都旅行", vm.cancelUndoOverlap()?.title)
    vm.undoStatus()
    advanceUntilIdle()
    coVerify(exactly = 0) { planRepository.undoPlanStatus(any()) }

    // 重ならなければ取り消せる。
    datedPlans.value = emptyList()
    advanceUntilIdle()
    assertEquals(null, vm.cancelUndoOverlap())
    vm.undoStatus()
    advanceUntilIdle()
    coVerify { planRepository.undoPlanStatus(1L) }
  }

  @Test
  fun setTrackLinked_waitsForSave_andShowsAtOnce() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } returns 1L
    tracks.value = listOf(gpsTrack(30L, Date(0)), gpsTrack(31L, Date(0)))
    links.value = listOf(PlanTrackLink(31L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setTrackLinked(30L, linked = true)
    advanceUntilIdle()
    vm.setTrackLinked(31L, linked = false)
    advanceUntilIdle()

    // 保存までは書かない。見た目には入る（結び付ける予定は手の結び付き）。
    coVerify(exactly = 0) { planRepository.linkTrack(any(), any(), any()) }
    coVerify(exactly = 0) { planRepository.unlinkTrack(any(), any()) }
    assertEquals(listOf(30L to PlanTrackSource.MANUAL), vm.actuals.state.value.linked.map { it.track.id to it.source })
    assertTrue("保存を押せる", vm.edit.canSave)
    assertTrue("戻るときに聞く", vm.edit.hasUnsavedChanges)

    val event = async { vm.events.first() }
    runCurrent()
    vm.save()
    advanceUntilIdle()
    coVerify { planRepository.savePlan(any(), any(), setOf(31L), setOf(30L)) }
    // 保存しても画面に残り、一言を出す。結び付きの予定は保存済みになって消える。
    assertEquals(PlanDetailEvent.Message("保存しました"), event.await())
    assertEquals(emptySet<Long>(), vm.edit.linkTrackIds)
    assertFalse(vm.edit.hasUnsavedChanges)
  }

  @Test
  fun savingFromTheLeaveDialog_leaves() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } returns 1L
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    val event = async { vm.events.first() }
    runCurrent()
    vm.save(leave = true)
    advanceUntilIdle()

    assertEquals(PlanDetailEvent.Leave, event.await())
  }

  @Test
  fun pressingSaveTwice_savesOnce() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } returns 1L
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.save()
    vm.save()
    advanceUntilIdle()

    coVerify(exactly = 1) { planRepository.savePlan(any(), any(), any(), any()) }
  }

  @Test
  fun whileSaving_editsAreNotAccepted_andTheButtonSaysSaving() = runTest(testDispatcher) {
    val written = CompletableDeferred<Long>()
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } coAnswers { written.await() }
    val vm = viewModel()
    advanceUntilIdle()
    vm.addMemo(1, "昼食", null, null)

    vm.save()
    advanceUntilIdle()
    assertTrue(vm.edit.isSaving)
    // 書いている間の編集は受け付けない（書き終えると保存した中身で作り直すので）。
    vm.addMemo(1, "書いている間のメモ", null, null)
    assertEquals(listOf<String?>("昼食"), vm.titles)

    written.complete(1L)
    advanceUntilIdle()
    assertFalse(vm.edit.isSaving)
  }

  @Test
  fun whenSavingFails_theDraftIsKept_andCanBeSavedAgain() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } throws IllegalStateException("書けなかった")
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
    tracks.value = listOf(gpsTrack(20L, Date(0)))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setTrackLinked(20L, linked = true)
    vm.setTrackLinked(21L, linked = false)

    assertEquals(emptySet<Long>(), vm.edit.linkTrackIds)
    assertEquals(emptySet<Long>(), vm.edit.unlinkTrackIds)
    assertFalse(vm.edit.canUndo)
  }

  @Test
  fun aNewPlan_canLinkTracks_andTheyAreSavedWithThePlan() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } returns 2L
    coEvery { planRepository.saveDraft(any(), any(), any(), any()) } returns 5L
    tracks.value = listOf(gpsTrack(30L, Date(0)))
    val vm = PlanDetailViewModel(planRepository, SavedStateHandle(), useCase, wishlistRepository, placeSearchRepository, gpsTrackRepository, stopRepository, liveStopRepository, testDispatcher, completion)
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setTrackLinked(30L, linked = true)
    advanceUntilIdle()
    assertEquals(listOf(30L), vm.actuals.state.value.linked.map { it.track.id })
    assertTrue(vm.edit.canSave)

    // 下書きにも残る。
    vm.saveDraft()
    advanceUntilIdle()
    coVerify { planRepository.saveDraft(null, any(), emptySet(), setOf(30L)) }
    assertFalse(vm.edit.hasUnsavedChanges)

    vm.save()
    advanceUntilIdle()
    coVerify { planRepository.savePlan(any(), 5L, emptySet(), setOf(30L)) }
  }

  @Test
  fun linksInADraft_areRestored() = runTest(testDispatcher) {
    val saved = PlanDetail(Plan(1L, "鎌倉", null, null, 1, Date(0), Date(0)), emptyList())
    coEvery { planRepository.loadDraft(1L, any()) } returns StoredPlanDraft(5L, saved, Date(0), unlinkTrackIds = emptySet(), linkTrackIds = setOf(30L))
    tracks.value = listOf(gpsTrack(30L, Date(0)))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    assertEquals(listOf(30L), vm.actuals.state.value.linked.map { it.track.id })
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
    vm.updateTitleAndNote("鎌倉と江の島", null)
    assertFalse("新しい操作で進める先は捨てる", vm.edit.canRedo)
    vm.undo()
    assertEquals("鎌倉", vm.edit.detail.plan.title)
    assertEquals(listOf("昼食"), vm.titles)
  }

  @Test
  fun operationsThatChangeNothing_areNotCounted() = runTest(testDispatcher) {
    val vm = viewModel()
    advanceUntilIdle()

    vm.updateTitleAndNote("鎌倉", null)
    vm.removeItem(99L)
    vm.setDates(null, 3)

    assertFalse(vm.edit.canUndo)
    assertFalse(vm.edit.showsEditActions)
  }

  @Test
  fun datesAndTheUnlinkChoice_areUndoneTogether_andRelinkingIsUndoneToo() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    tracks.value = listOf(gpsTrack(20L, Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    assertEquals(setOf(20L), vm.edit.unlinkTrackIds)
    vm.undo()
    assertEquals(day, vm.edit.detail.plan.startDate)
    assertEquals(emptySet<Long>(), vm.edit.unlinkTrackIds)

    // 進めてから結び付け直すのも 1 つの操作（戻すと外す予定に戻る）。
    vm.redo()
    advanceUntilIdle()
    vm.setTrackLinked(20L, linked = true)
    assertEquals(emptySet<Long>(), vm.edit.unlinkTrackIds)
    vm.undo()
    assertEquals(setOf(20L), vm.edit.unlinkTrackIds)
    vm.redo()
    assertEquals(day.plusDays(7), vm.edit.detail.plan.startDate)
    assertEquals(emptySet<Long>(), vm.edit.unlinkTrackIds)
  }

  @Test
  fun relinkingAfterUndoingTheUnlinkChoice_isNothing_soRedoStillWorks() = runTest(testDispatcher) {
    val day = LocalDate.of(2026, 11, 30)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(Plan(1L, "鎌倉", null, day, 1, Date(0), Date(0)), emptyList())
    tracks.value = listOf(gpsTrack(20L, Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())))
    links.value = listOf(PlanTrackLink(20L, 1L, PlanTrackSource.START))
    val vm = viewModel()
    backgroundScope.launch { vm.actuals.state.collect {} }
    advanceUntilIdle()

    vm.setDates(day.plusDays(7), 1, unlinkOutside = true)
    vm.undo()
    advanceUntilIdle()
    // 戻した後はもう結び付いて見えているので、結び付けても何も変わらない（進める先も残る）。
    vm.setTrackLinked(20L, linked = true)
    assertTrue(vm.edit.canRedo)
    vm.redo()

    assertEquals(day.plusDays(7), vm.edit.detail.plan.startDate)
    assertEquals(setOf(20L), vm.edit.unlinkTrackIds)
  }

  @Test
  fun savingADraft_keepsTheHistory_andSavedPlansCanSaveDrafts() = runTest(testDispatcher) {
    coEvery { planRepository.saveDraft(any(), any(), any(), any()) } returns 5L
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
    coVerify { planRepository.saveDraft(any(), any(), emptySet(), emptySet()) }
  }

  @Test
  fun undo_keepsPlaceNamesUpToDate_andResetsADayThatIsGone() = runTest(testDispatcher) {
    places.value = mapOf(9L to newPlace.copy(name = "35.0, 139.0"))
    val vm = viewModel()
    backgroundScope.launch { vm.places.collect {} }
    advanceUntilIdle()

    vm.addPlaces(1, listOf(9L))
    vm.setDates(null, 4)
    vm.selectDay(4)
    // 名前は後から入る（操作に数えない）。
    places.value = mapOf(9L to newPlace)
    advanceUntilIdle()

    vm.undo()
    assertEquals(null, vm.selectedDay.value)
    vm.undo()
    vm.redo()
    assertEquals("新しい店", vm.edit.detail.items.single().place?.name)
  }

  @Test
  fun `この版から編集するで、版の中身を保存していない変更として読み込み、もう無い場所の行は外す`() = runTest(testDispatcher) {
    places.value = mapOf(10L to PlanPlace(10L, "今の名前", 35.1, 139.1))
    val version = PlanDetail(
      Plan(1L, "前の鎌倉", "前のメモ", LocalDate.of(2026, 12, 1), 2, Date(0), Date(0)),
      listOf(
        PlanItem(1, 1L, 1, 0, PlanPlace(10L, "前の名前", 35.0, 139.0), null, null, 600, 60),
        PlanItem(2, 1L, 2, 0, PlanPlace(99L, "消した場所", 35.0, 139.0), null, null, null, null),
        PlanItem(3, 1L, 2, 1, null, "昼ごはん", null, 720, null),
      ),
    )
    coEvery { planRepository.loadHistory(1L) } returns PlanHistoryLog(versions = listOf(PlanVersion(7L, Date(0), null, version)))
    val vm = viewModel()
    advanceUntilIdle()
    assertFalse(vm.hasEditsToReplace)

    vm.loadHistory()
    advanceUntilIdle()
    vm.editFromVersion(7L)
    advanceUntilIdle()

    val detail = vm.edit.detail
    assertEquals("前の鎌倉", detail.plan.title)
    assertEquals(2, detail.plan.dayCount)
    assertEquals(listOf("今の名前", "昼ごはん"), detail.items.map { it.label })
    assertTrue(detail.items.all { it.id < 0 })
    assertTrue(vm.edit.canSave)
    assertTrue(vm.hasEditsToReplace)
    assertEquals("版を読み込みました（もう無い場所の行 1 件は外しました）", vm.pendingMessage.value)
    vm.consumePendingMessage()
    assertEquals(null, vm.pendingMessage.value)

    // 一つ戻すで、読み込む前に戻る。
    vm.undo()
    assertEquals("鎌倉", vm.edit.detail.plan.title)
  }

  private val completePrompt = PlanCompletePrompt(1L, "鎌倉", placeCount = 0, visitedCount = 0, unvisitedNames = emptyList())

  @Test
  fun saving_comparesTheConditionsBeforeAndAfter_andAsksWhenANewOneIsMet() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } returns 1L
    val before = PlanCompletionCheck(allVisited = false, lastDay = null, today = LocalDate.now())
    coEvery { completion.before(1L, any()) } returns before
    coEvery { completion.checkOnSave(1L, before, any()) } returns completePrompt
    val vm = viewModel()
    advanceUntilIdle()

    // 保存の前の条件を取ってから保存し、前と比べて新しく当たれば聞く（比べ方は PlanCompletionTest）。
    vm.updateTitleAndNote("鎌倉散歩", "メモ")
    vm.save()
    advanceUntilIdle()
    assertEquals(completePrompt, vm.completionPrompt.value)
    coVerifyOrder {
      completion.before(1L, any())
      planRepository.savePlan(any(), any(), any(), any())
      completion.checkOnSave(1L, before, any())
    }

    // 「まだ続ける」（もう聞かないに付けない）なら何も書かない。
    vm.answerCompletion(complete = false, stopAsking = false)
    advanceUntilIdle()
    assertEquals(null, vm.completionPrompt.value)
    coVerify(exactly = 0) { completion.answer(any(), any(), any()) }

    // 「もう聞かない」に付けて「まだ続ける」。
    vm.updateTitleAndNote("鎌倉", null)
    vm.save()
    advanceUntilIdle()
    vm.answerCompletion(complete = false, stopAsking = true)
    advanceUntilIdle()
    assertEquals(null, vm.completionPrompt.value)
    coVerify { completion.answer(1L, complete = false, stopAsking = true) }
  }

  @Test
  fun saving_doesNotAsk_whenNothingNewIsMet_orWhenLeaving() = runTest(testDispatcher) {
    coEvery { planRepository.savePlan(any(), any(), any(), any()) } returns 1L
    val vm = viewModel()
    advanceUntilIdle()

    // 新しく当たった条件が無ければ聞かない。
    vm.setDates(null, 2)
    vm.save()
    advanceUntilIdle()
    assertEquals(null, vm.completionPrompt.value)

    // 戻るときの［保存］では確かめない（画面を離れるため）。
    coEvery { completion.checkOnSave(1L, any(), any()) } returns completePrompt
    vm.setDates(null, 1)
    vm.save(leave = true)
    advanceUntilIdle()
    assertEquals(null, vm.completionPrompt.value)
    coVerify(exactly = 1) { completion.checkOnSave(any(), any(), any()) }
  }

  @Test
  fun completionBanner_showsTheMetCondition_ofTheSavedTravelingPlan() = runTest(testDispatcher) {
    val place = PlanPlace(5L, "鶴岡八幡宮", 35.0, 139.0)
    val item = PlanItem(10L, 1L, 1, 0, place, null, null, null, null)
    val traveling = Plan(1L, "鎌倉", null, LocalDate.now().plusDays(2), 3, Date(0), Date(0), status = PlanStatus.TRAVELING)
    coEvery { planRepository.loadPlan(1L) } returns PlanDetail(traveling, listOf(item))
    savedPlanFlow.value = traveling
    links.value = listOf(PlanTrackLink(trackId = 7L, planId = 1L, source = PlanTrackSource.START))
    trackStarts.value = listOf(TrackStart(7L, Date(), isActive = false))
    val vm = viewModel()
    backgroundScope.launch { vm.completionBanner.collect {} }
    advanceUntilIdle()
    assertEquals("旅行の途中で場所が残っていれば出さない", null, vm.completionBanner.value)

    visits.value = listOf(TrackVisit(7L, 5L))
    advanceUntilIdle()
    assertEquals("計画した場所にすべて行きました", vm.completionBanner.value)

    // 記録中は出さない。
    trackStarts.value = listOf(TrackStart(7L, Date(), isActive = true))
    advanceUntilIdle()
    assertEquals(null, vm.completionBanner.value)

    // 完了にしたら出さない。
    trackStarts.value = listOf(TrackStart(7L, Date(), isActive = false))
    savedPlanFlow.value = traveling.copy(status = PlanStatus.DONE)
    advanceUntilIdle()
    assertEquals(null, vm.completionBanner.value)
  }

  private fun gpsTrack(id: Long, start: Date) = GpsTrack(id = id, startTime = start, endTime = start, isActive = false, createdAt = start, updatedAt = start)
}
