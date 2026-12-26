package com.pathly.domain.usecase

import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.place.Priority
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.policy.RequestPlaceNamePolicy
import com.pathly.domain.recording.DetectedStop
import com.pathly.domain.recording.FakeRecordingQueries
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.RecordingPolicy
import com.pathly.domain.track.StopsChanged
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.at
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import com.pathly.testing.n
import com.pathly.testing.uuid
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
import kotlin.uuid.Uuid

/**
 * 立ち寄りを直す手順（→ docs/specs/stops.md）。経路の集約・場所の集約はメモリの偽物で、行きたいの見直しは本物のポリシーが
 * 保存された立ち寄りを見て行う。操作ごとに `StopsChanged` が出て、行きたいが立ち寄りの事実に合うこと・使われなくなった自動の場所を
 * 回収のポリシーが片付けることを確かめる。
 */
class StopEditUseCaseTest {

  private val tracks = FakeTrackRepository()

  /** 確保で作る場所には 30 から id を振る。 */
  private val places = FakePlaceRepository()
  private val outbox = FakeOutbox()
  private val clock = Clock.fixed(at(1000), ZoneOffset.UTC)
  private val recorded = RecordingPolicy()
  private val plans = FakePlanRepository()
  private val unitOfWork = testUnitOfWork(
    ReconcileWishesPolicy(places, TrackBackedPlaceStopsQueries(tracks), clock),
    RecycleUnusedPlacesPolicy(places, TrackBackedPlaceStopsQueries(tracks), FakePlanLinkQueries(plans, FakePlanDraftRepository()), FakeRecordingQueries(FakeRecordingRepository())),
    recorded,
    RequestPlaceNamePolicy(places, TrackBackedPlaceStopsQueries(tracks)),
    outbox = outbox,
  )
  private val useCase = StopEditUseCase(unitOfWork, tracks, places, testPlaceAllocation(places, clock), clock, testFacilityResolver(places))

  /** 行きたい（[T0] から 60 分後に入れた）がある場所。 */
  private fun wishedPlace(id: Uuid, source: PlaceSource = PlaceSource.USER): Place = testPlace(id, wish = Wish(uuid(500 + id.n), Priority.HIGH, at(60), at(60))).withSource(source)

  /** 立ち寄り [stopId] で終わった行きたいの履歴を持つ場所。 */
  private fun fulfilledPlace(id: Uuid, stopId: Uuid, wishedMin: Long = 60, arrivalMin: Long): Place = testPlace(
    id,
    fulfillments = listOf(fulfillment(uuid(700 + stopId.n), stopId, wishedMin, arrivalMin)),
  )

  private fun fulfillment(rowId: Uuid, stopId: Uuid, wishedMin: Long, arrivalMin: Long) = WishFulfillment(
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
  fun addCandidates_addsStops_fulfillsWish_andDefersNameResolution() = runTest {
    tracks.put(testTrack())
    // 候補の座標の 30m 以内にある場所に寄せる。
    places.put(wishedPlace(uuid(10)))

    val added = useCase.addCandidates(uuid(1), listOf(candidate(arrivalMin = 90)))

    assertEquals(1, added)
    val stop = tracks.loadStopsOf(uuid(1)).single()
    assertEquals(PlaceId(uuid(10)), stop.placeId)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10))))), stopsChanged())
    // 入れた後の立ち寄りで「行った」になる（→ adr/0036）。
    assertNull(places[uuid(10)]?.wish)
    assertEquals(stop.id, places[uuid(10)]?.fulfillments?.single()?.stopId)
    // 名前の解決は通信しないで、アウトボックスに積む（→ adr/0074）。
    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(10)))), outbox.pending)
  }

  @Test
  fun addCandidates_unknownTrack_addsNothing() = runTest {
    assertEquals(0, useCase.addCandidates(uuid(9), listOf(candidate(arrivalMin = 90))))
    assertTrue(recorded.events.isEmpty())
  }

  // ---- 付け替える ----

  @Test
  fun reassign_toChosenFacility_reportsBothPlaces_restoresOldWish_andDisposesUnusedOldPlace() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(fulfilledPlace(uuid(10), stopId = uuid(1), arrivalMin = 90).withSource(PlaceSource.DETECTED))
    // 選んだ施設を持つ場所に寄せる。
    places.put(testPlace(uuid(20), facility = FacilityLink("g-1", "売店")))
    // 行きたいが戻るので、前の場所は使われている（検出由来でも片付けない）。

    useCase.reassign(uuid(1), uuid(1), StopPlaceChoice.Facility(PickedFacility.Confirmed("g-1", "売店"), 35.0, 139.0))

    assertEquals(PlaceId(uuid(20)), tracks.loadStopsOf(uuid(1)).single().placeId)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10)), PlaceId(uuid(20))))), stopsChanged())
    // 終わらせた立ち寄りがほかの場所へ移ったので、行きたいに戻る（→ adr/0065）。
    assertTrue(places[uuid(10)]!!.fulfillments.isEmpty())
    assertEquals(at(60), places[uuid(10)]?.wish?.wishedAt)
    assertNotNull(places[uuid(10)])
  }

  @Test
  fun reassign_disposesOldDetectedPlaceThatIsNoLongerUsed() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(testPlace(uuid(10)).withSource(PlaceSource.DETECTED))

    useCase.reassign(uuid(1), uuid(1), StopPlaceChoice.New("  売店 "))

    // 新しい場所は、前の場所のアンカーで作る（座標で寄せない）。
    val created = checkNotNull(places[places.created()])
    assertEquals(PlaceId(places.created()), tracks.loadStopsOf(uuid(1)).single().placeId)
    assertEquals("売店", created.name?.value)
    assertEquals(PlaceSource.USER, created.source)
    assertEquals(places.all.first { it.id == PlaceId(places.created()) }.anchor, testPlace(uuid(10)).anchor)
    assertNull(places[uuid(10)])
  }

  @Test
  fun reassign_toTheCurrentPlace_isNoOp() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(testPlace(uuid(10)).withSource(PlaceSource.DETECTED))

    // シートの既定（いまの場所）のまま確定しても何も変えない。検出の場所を自分で選んだ印（USER）にもしない。
    useCase.reassign(uuid(1), uuid(1), StopPlaceChoice.Existing(uuid(10)))

    assertEquals(0, tracks.saveCount)
    assertEquals(PlaceSource.DETECTED, places[uuid(10)]?.source)
  }

  @Test
  fun reassign_toARegisteredPlace_keepsItsNameAndFacility() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(testPlace(uuid(10)).withSource(PlaceSource.DETECTED))
    places.put(testPlace(uuid(20), name = "駅前の店", facility = FacilityLink("g-2", "駅前ストア")).withSource(PlaceSource.DETECTED))

    // 地図の登録済みの場所のマーカー・一覧の登録済みの場所を選んだ。
    useCase.reassign(uuid(1), uuid(1), StopPlaceChoice.Existing(uuid(20)))

    assertEquals(PlaceId(uuid(20)), tracks.loadStopsOf(uuid(1)).single().placeId)
    assertEquals("駅前の店", places[uuid(20)]?.name?.value)
    assertEquals("g-2", places[uuid(20)]?.facility?.googlePlaceId)
    // 自分で選んだので、自動の回収から守る。
    assertEquals(PlaceSource.USER, places[uuid(20)]?.source)
  }

  @Test
  fun reassign_toANewPlaceAtThePointedSpot_isNotJoinedToNearbyPlaces_norLinkedToAFacilityLater() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(testPlace(uuid(10)))
    val pointed = Coordinate(35.0005, 139.0005)
    // 指した地点のすぐ近くに場所があっても寄せない。
    places.put(testPlace(uuid(20), anchor = pointed))

    useCase.reassign(uuid(1), uuid(1), StopPlaceChoice.New(name = null, at = pointed))

    val created = checkNotNull(places[places.created()])
    assertEquals(PlaceId(places.created()), tracks.loadStopsOf(uuid(1)).single().placeId)
    assertEquals(pointed, created.anchor)
    // 自分で空き地点を指したので、名前が無くても近くの施設へ自動で紐付けない（解決の記録を付ける）。
    assertNotNull(created.resolution)
  }

  // ---- 期間・メモ ----

  @Test
  fun changePeriod_movingArrivalBeforeWish_restoresTheWish() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(fulfilledPlace(uuid(10), stopId = uuid(1), arrivalMin = 90))

    useCase.changePeriod(uuid(1), uuid(1), Date.from(at(30)), Date.from(at(40)))

    assertEquals(StayPeriod(at(30), at(40)), tracks.loadStopsOf(uuid(1)).single().period)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10))))), stopsChanged())
    // 到着が入れた日時より前になったので、その立ち寄りではもう「行った」にならない（→ adr/0065）。
    assertEquals(at(60), places[uuid(10)]?.wish?.wishedAt)
  }

  @Test
  fun changePeriod_sameArrivalAndDeparture_isSaved() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    useCase.changePeriod(uuid(1), uuid(1), Date.from(at(95)), Date.from(at(95)))
    assertEquals(StayPeriod(at(95), at(95)), tracks.loadStopsOf(uuid(1)).single().period)
  }

  @Test
  fun changePeriod_arrivalAfterDeparture_isIgnored() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    useCase.changePeriod(uuid(1), uuid(1), Date.from(at(100)), Date.from(at(95)))
    assertEquals(StayPeriod(at(90), at(100)), tracks.loadStopsOf(uuid(1)).single().period)
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun editNote_savesWithoutStopsChanged() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    useCase.editNote(uuid(1), uuid(1), "  夕飯 ")
    assertEquals("夕飯", tracks.loadStopsOf(uuid(1)).single().note?.value)
    useCase.editNote(uuid(1), uuid(1), "   ")
    assertNull(tracks.loadStopsOf(uuid(1)).single().note)
    assertTrue(stopsChanged().isEmpty())
  }

  // ---- まとめる ----

  @Test
  fun merge_repointsHistoryToSurvivor_keepingLaterRounds() = runTest {
    // 1 回目は立ち寄り 2 で、2 回目は立ち寄り 3 で終わった。1 と 2 をまとめても、1 回目の履歴は消えずに 1 を指す。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 70), testStop(uuid(2), uuid(10), arrivalMin = 80), testStop(uuid(3), uuid(10), arrivalMin = 300))))
    places.put(
      testPlace(
        uuid(10),
        fulfillments = listOf(fulfillment(uuid(701), stopId = uuid(2), wishedMin = 60, arrivalMin = 80), fulfillment(uuid(702), stopId = uuid(3), wishedMin = 200, arrivalMin = 300)),
      ),
    )

    val result = useCase.merge(uuid(1), listOf(uuid(1), uuid(2)))!!

    assertEquals(uuid(1), result.result.survivingStopId)
    assertEquals(2, result.result.mergedCount)
    assertEquals(listOf(StopId(uuid(1)), StopId(uuid(3))), tracks.loadStopsOf(uuid(1)).map { it.id })
    assertEquals(listOf(StopId(uuid(1)), StopId(uuid(3))), places[uuid(10)]!!.fulfillments.map { it.stopId })
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10))))), stopsChanged())
  }

  @Test
  fun merge_differentPlaces_writesNothing() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 70), testStop(uuid(2), uuid(20), arrivalMin = 80))))
    assertNull(useCase.merge(uuid(1), listOf(uuid(1), uuid(2))))
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun merge_thenUndo_restoresAbsorbedStopAndSurvivor() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 70, note = "a"), testStop(uuid(2), uuid(10), arrivalMin = 80, note = "b"))))
    places.put(fulfilledPlace(uuid(10), stopId = uuid(2), arrivalMin = 80))
    val before = tracks.loadStopsOf(uuid(1))

    val merged = useCase.merge(uuid(1), listOf(uuid(1), uuid(2)))!!
    assertTrue(useCase.undo(merged.undoToken))

    assertEquals(before, tracks.loadStopsOf(uuid(1)))
    assertEquals(StopId(uuid(2)), places[uuid(10)]!!.fulfillments.single().stopId)
  }

  // ---- 消す・取り消す ----

  @Test
  fun delete_restoresWish_andDisposesOnlyUnusedDetectedPlaces() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90), testStop(uuid(2), uuid(20), arrivalMin = 120), testStop(uuid(3), uuid(30), arrivalMin = 150))))
    places.put(fulfilledPlace(uuid(10), stopId = uuid(1), arrivalMin = 90))
    places.put(testPlace(uuid(20)).withSource(PlaceSource.DETECTED))
    places.put(testPlace(uuid(30)))

    val result = useCase.delete(uuid(1), listOf(uuid(1), uuid(2))).result

    assertEquals(2, result.stopsDeleted)
    assertEquals(listOf(StopId(uuid(3))), tracks.loadStopsOf(uuid(1)).map { it.id })
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10)), PlaceId(uuid(20))))), stopsChanged())
    // 消した立ち寄りで終わった行きたいは戻る（→ adr/0065）。
    assertEquals(at(60), places[uuid(10)]?.wish?.wishedAt)
    assertTrue(places[uuid(10)]!!.fulfillments.isEmpty())
    assertNull("使われない検出由来の場所は片付ける", places[uuid(20)])
    assertNotNull(places[uuid(30)])
  }

  @Test
  fun delete_thenUndo_restoresStopsWishesAndDisposedPlace() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90), testStop(uuid(2), uuid(20), arrivalMin = 120))))
    places.put(fulfilledPlace(uuid(10), stopId = uuid(1), arrivalMin = 90))
    places.put(testPlace(uuid(20)).withSource(PlaceSource.DETECTED))
    val stopsBefore = tracks.loadStopsOf(uuid(1))
    val place10Before = places[uuid(10)]!!.fulfillments

    val deleted = useCase.delete(uuid(1), listOf(uuid(1), uuid(2)))
    assertTrue(useCase.undo(deleted.undoToken))

    assertEquals("立ち寄りは元の id のまま戻る", stopsBefore, tracks.loadStopsOf(uuid(1)))
    assertEquals("行きたいの履歴も消す前に戻る", place10Before, places[uuid(10)]!!.fulfillments)
    assertNull(places[uuid(10)]!!.wish)
    assertNotNull("片付けた場所も戻る", places[uuid(20)])
  }

  @Test
  fun undo_afterAnotherWriteToTheSameTrack_doesNothing() = runTest {
    // 記録中の検出などが、取り消すまでに同じ経路へ立ち寄りを足したら、取り消しは何もしない（足した立ち寄りを消さない）。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    val deleted = useCase.delete(uuid(1), listOf(uuid(1)))
    useCase.addCandidates(uuid(1), listOf(candidate(arrivalMin = 300)))

    assertFalse(useCase.undo(deleted.undoToken))
    assertEquals(listOf(PlaceId(places.created())), tracks.loadStopsOf(uuid(1)).map { it.placeId })
  }

  @Test
  fun undo_oldToken_doesNothing() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90), testStop(uuid(2), uuid(10), arrivalMin = 120))))
    val first = useCase.delete(uuid(1), listOf(uuid(1)))
    useCase.delete(uuid(1), listOf(uuid(2)))

    assertFalse(useCase.undo(first.undoToken))
    assertTrue(tracks.loadStopsOf(uuid(1)).isEmpty())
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

  private fun Place.withSource(source: PlaceSource) = Place(
    id = id,
    anchor = anchor,
    source = source,
    name = name,
    note = note,
    region = region,
    facility = facility,
    mapPois = mapPois,
    resolution = resolution,
    wish = wish,
    visitedMarkedAt = visitedMarkedAt,
    fulfillments = fulfillments,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )
}
