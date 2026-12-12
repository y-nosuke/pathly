package com.pathly.domain.usecase

import com.pathly.domain.model.DetectedStop
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.Priority
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.model.WishFulfillmentSource
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.Place
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.testPlace
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.recording.FakeRecordingQueries
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.RecordingPolicy
import com.pathly.domain.track.StopsChanged
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.at
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.ZoneOffset
import java.util.Date

/**
 * 立ち寄りを直す手順（→ docs/specs/stops.md）。経路の集約・場所の集約はメモリの偽物で、行きたいの見直しは本物のポリシーが
 * 保存された立ち寄りを見て行う。操作ごとに `StopsChanged` が出て、行きたいが立ち寄りの事実に合うこと・使われなくなった自動の場所を
 * 回収のポリシーが片付けることを確かめる。
 */
class StopEditUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val places = FakePlaceRepository()
  private val stopPlaces = FakeStopPlaces()
  private val clock = Clock.fixed(at(1000), ZoneOffset.UTC)
  private val recorded = RecordingPolicy()
  private val plans = FakePlanRepository()
  private val unitOfWork = testUnitOfWork(
    ReconcileWishesPolicy(places, TrackBackedPlaceStopsQueries(tracks), clock),
    RecycleUnusedPlacesPolicy(places, TrackBackedPlaceStopsQueries(tracks), FakePlanLinkQueries(plans, FakePlanDraftRepository()), FakeRecordingQueries(FakeRecordingRepository())),
    recorded,
  )
  private val useCase = StopEditUseCase(unitOfWork, tracks, places, stopPlaces, clock)

  /** 行きたい（[T0] から 60 分後に入れた）がある場所。 */
  private fun wishedPlace(id: Long, source: PlaceSource = PlaceSource.USER): Place = testPlace(id, wish = Wish(500 + id, Priority.HIGH, at(60), at(60))).withSource(source)

  /** 立ち寄り [stopId] で終わった行きたいの履歴を持つ場所。 */
  private fun fulfilledPlace(id: Long, stopId: Long, wishedMin: Long = 60, arrivalMin: Long): Place = testPlace(
    id,
    fulfillments = listOf(fulfillment(700 + stopId, stopId, wishedMin, arrivalMin)),
  )

  private fun fulfillment(rowId: Long, stopId: Long, wishedMin: Long, arrivalMin: Long) = WishFulfillment(
    rowId = rowId,
    priority = Priority.HIGH,
    wishedAt = at(wishedMin),
    fulfilledAt = at(arrivalMin),
    source = WishFulfillmentSource.STOP,
    stopId = StopId(stopId),
  )

  private fun stopsChanged() = recorded.events.filterIsInstance<StopsChanged>()

  // ---- 足す（再解析） ----

  @Test
  fun addCandidates_addsStops_fulfillsWish_andResolvesNamesAfterCommit() = runTest {
    tracks.put(testTrack())
    places.put(wishedPlace(10))
    stopPlaces.nextPlace = PlaceId(10)

    val added = useCase.addCandidates(1L, listOf(candidate(arrivalMin = 90)))

    assertEquals(1, added)
    val stop = tracks.stopsOf(1L).single()
    assertEquals(PlaceId(10), stop.placeId)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(10)))), stopsChanged())
    // 入れた後の立ち寄りで「行った」になる（→ adr/0036）。
    assertNull(places[10]?.wish)
    assertEquals(stop.id, places[10]?.fulfillments?.single()?.stopId)
    assertEquals("名前の解決はコミットの後", listOf(TrackId(1)), stopPlaces.resolvedTracks)
  }

  @Test
  fun addCandidates_unknownTrack_addsNothing() = runTest {
    assertEquals(0, useCase.addCandidates(9L, listOf(candidate(arrivalMin = 90))))
    assertTrue(recorded.events.isEmpty())
  }

  // ---- 付け替える ----

  @Test
  fun reassign_toChosenFacility_reportsBothPlaces_restoresOldWish_andDisposesUnusedOldPlace() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    places.put(fulfilledPlace(10, stopId = 1, arrivalMin = 90).withSource(PlaceSource.DETECTED))
    places.put(testPlace(20))
    stopPlaces.nextPlace = PlaceId(20)
    // 行きたいが戻るので、前の場所は使われている（検出由来でも片付けない）。

    useCase.reassign(1L, 1L, chosen = facility(), customName = null)

    assertEquals(PlaceId(20), tracks.stopsOf(1L).single().placeId)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(10), PlaceId(20)))), stopsChanged())
    // 終わらせた立ち寄りがほかの場所へ移ったので、行きたいに戻る（→ adr/0065）。
    assertTrue(places[10]!!.fulfillments.isEmpty())
    assertEquals(at(60), places[10]?.wish?.wishedAt)
    assertNotNull(places[10])
  }

  @Test
  fun reassign_disposesOldDetectedPlaceThatIsNoLongerUsed() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    places.put(testPlace(10).withSource(PlaceSource.DETECTED))

    useCase.reassign(1L, 1L, chosen = null, customName = "  売店 ")

    assertEquals("名前だけなら前の場所の座標で新しい場所を作る", listOf(PlaceId(10) to "売店"), stopPlaces.namedPlaces)
    assertNull(places[10])
  }

  @Test
  fun reassign_nothingChosen_isNoOp() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    useCase.reassign(1L, 1L, chosen = null, customName = "  ")
    assertEquals(0, tracks.saveCount)
  }

  // ---- 期間・メモ ----

  @Test
  fun changePeriod_movingArrivalBeforeWish_restoresTheWish() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    places.put(fulfilledPlace(10, stopId = 1, arrivalMin = 90))

    useCase.changePeriod(1L, 1L, Date.from(at(30)), Date.from(at(40)))

    assertEquals(StayPeriod(at(30), at(40)), tracks.stopsOf(1L).single().period)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(10)))), stopsChanged())
    // 到着が入れた日時より前になったので、その立ち寄りではもう「行った」にならない（→ adr/0065）。
    assertEquals(at(60), places[10]?.wish?.wishedAt)
  }

  @Test
  fun changePeriod_sameArrivalAndDeparture_isSaved() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    useCase.changePeriod(1L, 1L, Date.from(at(95)), Date.from(at(95)))
    assertEquals(StayPeriod(at(95), at(95)), tracks.stopsOf(1L).single().period)
  }

  @Test
  fun changePeriod_arrivalAfterDeparture_isIgnored() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    useCase.changePeriod(1L, 1L, Date.from(at(100)), Date.from(at(95)))
    assertEquals(StayPeriod(at(90), at(100)), tracks.stopsOf(1L).single().period)
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun editNote_savesWithoutStopsChanged() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    useCase.editNote(1L, 1L, "  夕飯 ")
    assertEquals("夕飯", tracks.stopsOf(1L).single().note?.value)
    useCase.editNote(1L, 1L, "   ")
    assertNull(tracks.stopsOf(1L).single().note)
    assertTrue(stopsChanged().isEmpty())
  }

  // ---- まとめる ----

  @Test
  fun merge_repointsHistoryToSurvivor_keepingLaterRounds() = runTest {
    // 1 回目は立ち寄り 2 で、2 回目は立ち寄り 3 で終わった。1 と 2 をまとめても、1 回目の履歴は消えずに 1 を指す。
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 70), testStop(2, 10, arrivalMin = 80), testStop(3, 10, arrivalMin = 300))))
    places.put(
      testPlace(
        10,
        fulfillments = listOf(fulfillment(701, stopId = 2, wishedMin = 60, arrivalMin = 80), fulfillment(702, stopId = 3, wishedMin = 200, arrivalMin = 300)),
      ),
    )

    val result = useCase.merge(1L, listOf(1L, 2L))!!

    assertEquals(1L, result.result.survivingStopId)
    assertEquals(2, result.result.mergedCount)
    assertEquals(listOf(StopId(1), StopId(3)), tracks.stopsOf(1L).map { it.id })
    assertEquals(listOf(StopId(1), StopId(3)), places[10]!!.fulfillments.map { it.stopId })
    assertEquals(listOf(StopsChanged(setOf(PlaceId(10)))), stopsChanged())
  }

  @Test
  fun merge_differentPlaces_writesNothing() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 70), testStop(2, 20, arrivalMin = 80))))
    assertNull(useCase.merge(1L, listOf(1L, 2L)))
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun merge_thenUndo_restoresAbsorbedStopAndSurvivor() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 70, note = "a"), testStop(2, 10, arrivalMin = 80, note = "b"))))
    places.put(fulfilledPlace(10, stopId = 2, arrivalMin = 80))
    val before = tracks.stopsOf(1L)

    val merged = useCase.merge(1L, listOf(1L, 2L))!!
    assertTrue(useCase.undo(merged.undoToken))

    assertEquals(before, tracks.stopsOf(1L))
    assertEquals(StopId(2), places[10]!!.fulfillments.single().stopId)
  }

  // ---- 消す・取り消す ----

  @Test
  fun delete_restoresWish_andDisposesOnlyUnusedDetectedPlaces() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90), testStop(2, 20, arrivalMin = 120), testStop(3, 30, arrivalMin = 150))))
    places.put(fulfilledPlace(10, stopId = 1, arrivalMin = 90))
    places.put(testPlace(20).withSource(PlaceSource.DETECTED))
    places.put(testPlace(30))

    val result = useCase.delete(1L, listOf(1L, 2L)).result

    assertEquals(2, result.stopsDeleted)
    assertEquals(listOf(StopId(3)), tracks.stopsOf(1L).map { it.id })
    assertEquals(listOf(StopsChanged(setOf(PlaceId(10), PlaceId(20)))), stopsChanged())
    // 消した立ち寄りで終わった行きたいは戻る（→ adr/0065）。
    assertEquals(at(60), places[10]?.wish?.wishedAt)
    assertTrue(places[10]!!.fulfillments.isEmpty())
    assertNull("使われない検出由来の場所は片付ける", places[20])
    assertNotNull(places[30])
  }

  @Test
  fun delete_thenUndo_restoresStopsWishesAndDisposedPlace() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90), testStop(2, 20, arrivalMin = 120))))
    places.put(fulfilledPlace(10, stopId = 1, arrivalMin = 90))
    places.put(testPlace(20).withSource(PlaceSource.DETECTED))
    val stopsBefore = tracks.stopsOf(1L)
    val place10Before = places[10]!!.fulfillments

    val deleted = useCase.delete(1L, listOf(1L, 2L))
    assertTrue(useCase.undo(deleted.undoToken))

    assertEquals("立ち寄りは元の id のまま戻る", stopsBefore, tracks.stopsOf(1L))
    assertEquals("行きたいの履歴も消す前に戻る", place10Before, places[10]!!.fulfillments)
    assertNull(places[10]!!.wish)
    assertNotNull("片付けた場所も戻る", places[20])
  }

  @Test
  fun undo_afterAnotherWriteToTheSameTrack_doesNothing() = runTest {
    // 記録中の検出などが、取り消すまでに同じ経路へ立ち寄りを足したら、取り消しは何もしない（足した立ち寄りを消さない）。
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    val deleted = useCase.delete(1L, listOf(1L))
    stopPlaces.nextPlace = PlaceId(30)
    useCase.addCandidates(1L, listOf(candidate(arrivalMin = 300)))

    assertFalse(useCase.undo(deleted.undoToken))
    assertEquals(listOf(PlaceId(30)), tracks.stopsOf(1L).map { it.placeId })
  }

  @Test
  fun undo_oldToken_doesNothing() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90), testStop(2, 10, arrivalMin = 120))))
    val first = useCase.delete(1L, listOf(1L))
    useCase.delete(1L, listOf(2L))

    assertFalse(useCase.undo(first.undoToken))
    assertTrue(tracks.stopsOf(1L).isEmpty())
  }

  private fun candidate(arrivalMin: Long) = StopCandidate(
    DetectedStop(
      latitude = 35.0,
      longitude = 139.0,
      arrivalTime = Date.from(at(arrivalMin)),
      departureTime = Date.from(at(arrivalMin + 10)),
      pointCount = 5,
    ),
  )

  private fun facility() = PlaceSearchResult("g-1", "売店", null, null, 35.0, 139.0)

  private fun Place.withSource(source: PlaceSource) = Place(
    id = id,
    anchor = anchor,
    source = source,
    name = name,
    note = note,
    region = region,
    facility = facility,
    resolution = resolution,
    wish = wish,
    visitedMarkedAt = visitedMarkedAt,
    fulfillments = fulfillments,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )

  /** 場所を決める・片付ける今の道の偽物。 */
  class FakeStopPlaces : StopPlaces {
    var nextPlace = PlaceId(1)
    val namedPlaces = mutableListOf<Pair<PlaceId, String>>()
    val resolvedTracks = mutableListOf<TrackId>()

    override suspend fun placeForCandidate(candidate: StopCandidate): PlaceId = nextPlace

    override suspend fun placeForManualStop(
      latitude: Double,
      longitude: Double,
      name: String?,
      googlePlaceId: String?,
      googleName: String?,
      forceNewPlace: Boolean,
    ): PlaceId = nextPlace

    override suspend fun placeForChoice(chosen: PlaceSearchResult): PlaceId = nextPlace

    override suspend fun newNamedPlaceAt(near: PlaceId, name: String): PlaceId {
      namedPlaces += near to name
      return PlaceId(99)
    }

    override suspend fun placeForDetectedStay(center: Coordinate): PlaceId = nextPlace

    override suspend fun placeForLiveStop(latitude: Double, longitude: Double, name: String?, googlePlaceId: String?, googleName: String?): AllocatedPlace = AllocatedPlace(nextPlace, created = false)

    override suspend fun resolvePlaceIfUnresolved(placeId: PlaceId) = Unit

    override suspend fun resolveUnresolvedPlaces(trackId: TrackId) {
      resolvedTracks += trackId
    }
  }
}
