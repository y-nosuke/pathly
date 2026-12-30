package com.pathly.domain.usecase

import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.place.Priority
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanHistoryWriter
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.plan.PlanStatus
import com.pathly.domain.plan.PlanStatusReason
import com.pathly.domain.plan.PlanStatusTransition
import com.pathly.domain.plan.PlanTrack
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.plan.testContent
import com.pathly.domain.plan.testItem
import com.pathly.domain.plan.testPlan
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.policy.UnlinkDeletedTrackPolicy
import com.pathly.domain.recording.FakeRecordingQueries
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.Photo
import com.pathly.domain.track.PhotosAdded
import com.pathly.domain.track.PhotosRemoved
import com.pathly.domain.track.RecordingPolicy
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.TrackDeleted
import com.pathly.domain.track.TrackEdited
import com.pathly.domain.track.at
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.ZoneOffset

/** 経路を直す手順（名前・お気に入り・消す）。 */
class TrackEditUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val places = FakePlaceRepository()
  private val plans = FakePlanRepository()
  private val planQueries = FakePlanLinkQueries(plans, FakePlanDraftRepository())
  private val planHistory = FakePlanHistoryWriter(plans)
  private val clock = Clock.fixed(at(1000), ZoneOffset.UTC)
  private val recorded = RecordingPolicy()
  private val recordings = FakeRecordingRepository()
  private val unitOfWork = testUnitOfWork(
    ReconcileWishesPolicy(places, TrackBackedPlaceStopsQueries(tracks), clock),
    UnlinkDeletedTrackPolicy(plans, planQueries, clock),
    RecycleUnusedPlacesPolicy(places, TrackBackedPlaceStopsQueries(tracks), planQueries, FakeRecordingQueries(recordings)),
    PlanHistoryProjection(planHistory),
    recorded,
  )
  private val photos = FakePhotoStore()
  private val useCase = TrackEditUseCase(unitOfWork, tracks, places, testPlaceAllocation(places, clock), TrackBackedPlaceStopsQueries(tracks), clock, testFacilityResolver(places), photos)

  @Test
  fun delete_deletesImagesOfTheTrack_andPublishesPhotosRemoved() = runTest {
    val mine = Photo(uuid(501), uuid(1), null, at(10), "a")
    tracks.put(testTrack(photos = listOf(mine)))

    useCase.delete(uuid(1))

    assertEquals(listOf(mine.id), photos.deletedImages)
    assertTrue(PhotosRemoved(TrackId(uuid(1)), setOf("a")) in recorded.events)
  }

  @Test
  fun saveEdits_writesPhotoChanges_publishesEvents_andDeletesRemovedImages() = runTest {
    val kept = Photo(uuid(501), uuid(1), null, at(10), "kept")
    val removed = Photo(uuid(502), uuid(1), null, at(20), "removed")
    tracks.put(testTrack(photos = listOf(kept, removed)))
    val added = Photo(uuid(503), uuid(1), null, at(30), "added")

    useCase.saveEdits(
      uuid(1),
      listOf(TrackEdit.AddPhotos(listOf(added)), TrackEdit.RemovePhoto(removed.id), TrackEdit.SetPhotoStop(kept.id, uuid(7))),
    )

    assertEquals(listOf(kept.copy(stopId = uuid(7)), added), tracks[uuid(1)]?.photos)
    assertEquals(listOf(removed.id), photos.deletedImages)
    assertEquals(
      listOf(PhotosAdded(TrackId(uuid(1)), setOf("added")), PhotosRemoved(TrackId(uuid(1)), setOf("removed"))),
      recorded.events,
    )
  }

  @Test
  fun rename_andFavorite_areSavedWithTrackEdited() = runTest {
    tracks.put(testTrack())

    useCase.rename(uuid(1), "  鎌倉 ")
    useCase.setFavorite(uuid(1), true)

    assertEquals("鎌倉", tracks[uuid(1)]?.name)
    assertTrue(tracks[uuid(1)]!!.favorite)
    assertEquals(at(1000), tracks[uuid(1)]?.updatedAt)
    assertEquals(listOf(TrackEdited(TrackId(uuid(1))), TrackEdited(TrackId(uuid(1)))), recorded.events)
  }

  @Test
  fun delete_restoresWishesFinishedByItsStops_andUnlinksItFromThePlan() = runTest {
    // 経路を消すと、その経路の立ち寄りで終わった行きたいが戻る（行を消すのはポリシーの後なので、ポリシーは消える立ち寄りを外して判断する）。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(
      testPlace(
        uuid(10),
        fulfillments = listOf(WishFulfillment(uuid(701), Priority.HIGH, at(60), at(90), WishFulfillmentSource.STOP, StopId(uuid(1)))),
      ),
    )
    plans.put(testPlan(uuid(5), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(1)), PlanTrackSource.START), PlanTrack(TrackId(uuid(2)), PlanTrackSource.MANUAL))))
    plans.put(testPlan(uuid(6), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(3)), PlanTrackSource.START))))

    useCase.delete(uuid(1))

    assertNull(tracks[uuid(1)])
    assertEquals(listOf(TrackDeleted(TrackId(uuid(1)), setOf(PlaceId(uuid(10))), setOf(StopId(uuid(1))))), recorded.events.filterIsInstance<TrackDeleted>())
    assertTrue(places[uuid(10)]!!.fulfillments.isEmpty())
    assertEquals(at(60), places[uuid(10)]?.wish?.wishedAt)
    // 計画から結び付きが外れる。ほかの経路が残っていれば旅行中のまま。
    assertEquals(listOf(TrackId(uuid(2))), plans[uuid(5)]!!.tracks.map { it.trackId })
    assertEquals(PlanStatus.TRAVELING, plans[uuid(5)]!!.status)
    assertTrue(planHistory.statusChangesOf(uuid(5)).isEmpty())
  }

  @Test
  fun delete_theLastLinkedTrack_returnsThePlanToPlanning_withTheReason() = runTest {
    tracks.put(testTrack())
    plans.put(testPlan(uuid(5), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(1)), PlanTrackSource.START))))

    useCase.delete(uuid(1))

    assertTrue(plans[uuid(5)]!!.tracks.isEmpty())
    assertEquals(PlanStatus.PLANNING, plans[uuid(5)]!!.status)
    assertEquals(listOf(PlanStatusTransition(PlanStatus.PLANNING, PlanStatusReason.TRACK_DELETED, at(1000))), planHistory.statusChangesOf(uuid(5)).map { it.transition })
  }

  @Test
  fun stopChanges_doNotTouchThePlan() = runTest {
    // 自動の状態は結び付きだけで決まる（→ adr/0060）。立ち寄りの変化（StopsChanged）では計画を読みも書きもしない。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    plans.put(testPlan(uuid(5), status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(uuid(1)), PlanTrackSource.START))))
    val before = plans[uuid(5)]!!

    StopEditUseCase(unitOfWork, tracks, places, testPlaceAllocation(places, clock), clock, testFacilityResolver(places)).delete(uuid(1), listOf(uuid(1)))

    assertEquals(before.tracks, plans[uuid(5)]!!.tracks)
    assertEquals(PlanStatus.TRAVELING, plans[uuid(5)]!!.status)
    assertTrue(planHistory.statusChangesOf(uuid(5)).isEmpty())
  }

  @Test
  fun delete_recyclesDetectedPlacesNoLongerUsed_keepsTheOthers() = runTest {
    // 経路を消すと、その経路にしか立ち寄りの無い検出由来の場所は回収される（→ docs/specs/places.md の「消す」）。
    // 自分で作った場所・ほかの経路でも立ち寄った場所・計画に入れた場所は残る。
    tracks.put(testTrack(uuid(1), stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90), testStop(uuid(2), uuid(20), arrivalMin = 120), testStop(uuid(3), uuid(30), arrivalMin = 150), testStop(uuid(4), uuid(40), arrivalMin = 180))))
    tracks.put(testTrack(uuid(2), stops = listOf(testStop(uuid(5), uuid(20), arrivalMin = 300))))
    places.put(testPlace(uuid(10), source = PlaceSource.DETECTED))
    places.put(testPlace(uuid(20), source = PlaceSource.DETECTED))
    places.put(testPlace(uuid(30), source = PlaceSource.USER))
    places.put(testPlace(uuid(40), source = PlaceSource.DETECTED))
    plans.put(testPlan(uuid(5), content = testContent(items = listOf(testItem(1, 0, placeId = uuid(40))))))

    useCase.delete(uuid(1))

    assertNull("この経路にしか立ち寄りの無い検出由来の場所は回収する", places[uuid(10)])
    assertNotNull("ほかの経路でも立ち寄った場所は残す", places[uuid(20)])
    assertNotNull("自分で作った場所は残す", places[uuid(30)])
    assertNotNull("計画に入れた場所は残す", places[uuid(40)])
  }

  @Test
  fun delete_keepsThePlaceHeldByTheStopBeingRecorded() = runTest {
    // 記録中の滞在が覚えている場所（近くの場所を使い回した）は、立ち寄りの行がまだ無くても回収しない。
    tracks.put(testTrack(uuid(1), stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90))))
    places.put(testPlace(uuid(10), source = PlaceSource.DETECTED))
    recordings.holding(trackId = uuid(2), placeId = uuid(10))

    useCase.delete(uuid(1))

    assertNotNull(places[uuid(10)])
  }

  @Test
  fun delete_unknownTrack_isNoOp() = runTest {
    useCase.delete(uuid(9))
    assertTrue(recorded.events.isEmpty())
  }

  // ---- 経路詳細で溜めた編集の保存（→ adr/0081・docs/specs/screens.md の「保存」） ----

  @Test
  fun saveEdits_appliesAllEditsInOrder_inOneWrite() = runTest {
    tracks.put(
      testTrack(
        stops = listOf(
          testStop(uuid(1), uuid(10), arrivalMin = 60, departureMin = 70, note = "朝"),
          testStop(uuid(2), uuid(10), arrivalMin = 80, departureMin = 90, note = "昼"),
          testStop(uuid(3), uuid(20), arrivalMin = 100),
          testStop(uuid(4), uuid(20), arrivalMin = 120),
        ),
      ),
    )
    places.put(testPlace(uuid(10)))
    places.put(testPlace(uuid(20)))
    places.put(testPlace(uuid(30)))
    val added = StopId(uuid(50))

    useCase.saveEdits(
      uuid(1),
      listOf(
        TrackEdit.Rename(" 鎌倉 "),
        TrackEdit.ChangeFavorite(true),
        TrackEdit.MergeStops(setOf(StopId(uuid(1)), StopId(uuid(2)))),
        TrackEdit.RemoveStops(setOf(StopId(uuid(3)))),
        TrackEdit.ChangeStopPeriod(StopId(uuid(4)), StayPeriod(at(110), at(130))),
        TrackEdit.AddStops(listOf(NewStop(added, StayPeriod(at(200), at(210)), NewStopPlace.Existing(PlaceId(uuid(30)))))),
        // 溜めている間に足した立ち寄りも、その id で直せる。
        TrackEdit.EditStopNote(added, Note.of("夜")),
      ),
    )

    val track = tracks[uuid(1)]!!
    assertEquals("鎌倉", track.name)
    assertTrue(track.favorite)
    assertEquals(listOf(StopId(uuid(1)), StopId(uuid(4)), added), track.stops.sortedBy { it.period.arrival }.map { it.id })
    val merged = track.stops.first { it.id == StopId(uuid(1)) }
    assertEquals(StayPeriod(at(60), at(90)), merged.period)
    assertEquals("朝\n昼", merged.note?.value)
    assertEquals(StayPeriod(at(110), at(130)), track.stops.first { it.id == StopId(uuid(4)) }.period)
    assertEquals(PlaceId(uuid(30)), track.stops.first { it.id == added }.placeId)
    assertEquals("夜", track.stops.first { it.id == added }.note?.value)
    assertEquals(1, tracks.saveCount)
  }

  @Test
  fun saveEdits_keepsStopsAddedWhileEditing_andSkipsEditsOfStopsGoneElsewhere() = runTest {
    // 開いたときは立ち寄り 1・2。溜めている間に、記録中の検出が 3 を足し、ほかの画面で 2 が消えた。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60), testStop(uuid(3), uuid(10), arrivalMin = 300)), recording = true))
    places.put(testPlace(uuid(10)))

    useCase.saveEdits(uuid(1), listOf(TrackEdit.EditStopNote(StopId(uuid(1)), Note.of("メモ")), TrackEdit.EditStopNote(StopId(uuid(2)), Note.of("消えた"))))

    val track = tracks[uuid(1)]!!
    assertEquals(setOf(StopId(uuid(1)), StopId(uuid(3))), track.stops.map { it.id }.toSet())
    assertEquals("メモ", track.stops.first { it.id == StopId(uuid(1)) }.note?.value)
  }

  @Test
  fun saveEdits_reassignAndPointedAdd_allocatePlacesWhenSaving() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10), source = PlaceSource.DETECTED))
    val added = StopId(uuid(50))

    useCase.saveEdits(
      uuid(1),
      listOf(
        TrackEdit.ReassignStop(StopId(uuid(1)), StopPlaceChoice.New(name = "隣の店")),
        TrackEdit.AddStops(listOf(NewStop(added, StayPeriod(at(100), at(110)), NewStopPlace.manual(35.5, 139.5, "公園", facility = null, pointedOnMap = true)))),
      ),
    )

    val track = tracks[uuid(1)]!!
    val reassigned = places[track.stops.first { it.id == StopId(uuid(1)) }.placeId.value]!!
    assertEquals("隣の店", reassigned.name?.value)
    val pointed = places[track.stops.first { it.id == added }.placeId.value]!!
    assertEquals("公園", pointed.name?.value)
    // 使われなくなった検出の場所は、保存のときに回収される。
    assertNull(places[uuid(10)])
  }

  @Test
  fun saveEdits_placeCreatedThenUnused_isDiscarded() = runTest {
    // 地図で指して足してから消した・新しい場所に選び直してから元の場所に戻した → 途中で作った場所は残さない。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10)))
    val added = StopId(uuid(50))

    useCase.saveEdits(
      uuid(1),
      listOf(
        TrackEdit.AddStops(listOf(NewStop(added, StayPeriod(at(100), at(110)), NewStopPlace.manual(35.5, 139.5, "公園", facility = null, pointedOnMap = true)))),
        TrackEdit.RemoveStops(setOf(added)),
        TrackEdit.ReassignStop(StopId(uuid(1)), StopPlaceChoice.New(name = "隣の店")),
        TrackEdit.ReassignStop(StopId(uuid(1)), StopPlaceChoice.Existing(uuid(10))),
      ),
    )

    assertEquals(PlaceId(uuid(10)), tracks[uuid(1)]!!.stops.single().placeId)
    assertTrue(places.createdIds.isEmpty())
  }

  @Test
  fun saveEdits_existingPlaceGoneWhileEditing_skipsThatEdit() = runTest {
    // 選んだ登録済みの場所 30 が、溜めている間に消された（まとめられた）。ほかの編集は入る。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10)))

    useCase.saveEdits(
      uuid(1),
      listOf(
        TrackEdit.ReassignStop(StopId(uuid(1)), StopPlaceChoice.Existing(uuid(30))),
        TrackEdit.AddStops(listOf(NewStop(StopId(uuid(50)), StayPeriod(at(100), at(110)), NewStopPlace.Existing(PlaceId(uuid(30)))))),
        TrackEdit.Rename("鎌倉"),
      ),
    )

    val track = tracks[uuid(1)]!!
    assertEquals("鎌倉", track.name)
    assertEquals(listOf(PlaceId(uuid(10))), track.stops.map { it.placeId })
  }

  @Test
  fun saveEdits_pickingPinOfStopAddedInDraft_usesThatStopsPlace() = runTest {
    // 下書きで足した立ち寄り A のピン（仮の場所。id は A の id）を押して、もう 1 件足す・1 を選び直す → A と同じ場所になる。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10)))
    val a = StopId(uuid(50))
    val b = StopId(uuid(51))

    useCase.saveEdits(
      uuid(1),
      listOf(
        TrackEdit.AddStops(listOf(NewStop(a, StayPeriod(at(100), at(110)), NewStopPlace.manual(35.5, 139.5, "公園", facility = null, pointedOnMap = true)))),
        TrackEdit.AddStops(listOf(NewStop(b, StayPeriod(at(200), at(210)), NewStopPlace.Existing(PlaceId(a.value))))),
        TrackEdit.ReassignStop(StopId(uuid(1)), StopPlaceChoice.Existing(a.value)),
      ),
    )

    val track = tracks[uuid(1)]!!
    val placeOfA = track.stops.first { it.id == a }.placeId
    assertEquals(placeOfA, track.stops.first { it.id == b }.placeId)
    assertEquals(placeOfA, track.stops.first { it.id == StopId(uuid(1)) }.placeId)
    assertEquals(listOf(placeOfA.value), places.createdIds)
  }

  // ---- 立ち寄りの行から直す場所の名前・行きたい ----

  private val pointedStop = StopId(uuid(50))
  private val addPointed = TrackEdit.AddStops(
    listOf(NewStop(pointedStop, StayPeriod(at(100), at(110)), NewStopPlace.manual(35.5, 139.5, "公園", facility = null, pointedOnMap = true))),
  )

  /** 施設 [googlePlaceId] を地図で指して足す（その施設を持つ場所があれば、保存のときにそこへ寄る）。 */
  private fun addFacility(googlePlaceId: String) = TrackEdit.AddStops(
    listOf(NewStop(pointedStop, StayPeriod(at(100), at(110)), NewStopPlace.manual(35.5, 139.5, null, PickedFacility.Confirmed(googlePlaceId, "施設"), pointedOnMap = true))),
  )

  @Test
  fun saveEdits_placeNameAndWish_areWrittenTouchingOnlyThoseItems() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    // メモは、溜めている間にほかの画面で書かれたもの。
    places.put(testPlace(uuid(10), note = "ほかの画面のメモ"))
    val target = StopPlaceTarget.Registered(PlaceId(uuid(10)))

    useCase.saveEdits(uuid(1), listOf(TrackEdit.RenamePlace(target, PlaceName.of("喫茶店")), TrackEdit.ChangeWish(target, true)))

    val place = places[uuid(10)]!!
    assertEquals("喫茶店", place.name?.value)
    assertEquals(Priority.MEDIUM, place.wish?.priority)
    assertEquals("ほかの画面のメモ", place.note?.value)
  }

  @Test
  fun saveEdits_wishTurnedOffThenOn_keepsTheCurrentWish() = runTest {
    // 外して付け直しただけなら、優先度も入れた日時も変わらない。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    val wish = Wish(uuid(701), Priority.HIGH, at(200), at(200))
    places.put(testPlace(uuid(10), wish = wish))
    val target = StopPlaceTarget.Registered(PlaceId(uuid(10)))

    useCase.saveEdits(uuid(1), listOf(TrackEdit.ChangeWish(target, false), TrackEdit.ChangeWish(target, true), TrackEdit.Rename("鎌倉")))

    assertEquals(wish, places[uuid(10)]!!.wish)
  }

  @Test
  fun saveEdits_wishOff_removesTheWish_andSkipsAPlaceGoneElsewhere() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10), wish = Wish(uuid(701), Priority.HIGH, at(200), at(200))))

    useCase.saveEdits(
      uuid(1),
      listOf(TrackEdit.ChangeWish(StopPlaceTarget.Registered(PlaceId(uuid(10))), false), TrackEdit.ChangeWish(StopPlaceTarget.Registered(PlaceId(uuid(99))), true)),
    )

    assertNull(places[uuid(10)]!!.wish)
    assertNull(places[uuid(99)])
  }

  @Test
  fun saveEdits_nameAndWishOfAStopAddedInDraft_goToItsNewPlace() = runTest {
    tracks.put(testTrack())
    val target = StopPlaceTarget.OfStop(pointedStop)

    useCase.saveEdits(uuid(1), listOf(addPointed, TrackEdit.RenamePlace(target, PlaceName.of("中央公園")), TrackEdit.ChangeWish(target, true)))

    val place = places[tracks[uuid(1)]!!.stops.single().placeId.value]!!
    assertEquals("中央公園", place.name?.value)
    assertNotNull(place.wish)
  }

  @Test
  fun saveEdits_wishOnAStopAddedThenRemoved_leavesNoPlace() = runTest {
    tracks.put(testTrack())

    useCase.saveEdits(uuid(1), listOf(addPointed, TrackEdit.ChangeWish(StopPlaceTarget.OfStop(pointedStop), true), TrackEdit.RemoveStops(setOf(pointedStop))))

    assertTrue(places.createdIds.isEmpty())
  }

  @Test
  fun saveEdits_addedStopJoiningAnExistingPlace_doesNotClearItsNameAndWish() = runTest {
    // 足した施設の場所がもうあった。旗を付けて外す・名前を付けて空に戻すをしても、見せていなかった今の名前と行きたいは残る。
    tracks.put(testTrack())
    val wish = Wish(uuid(701), Priority.HIGH, at(200), at(200))
    places.put(testPlace(uuid(10), name = "いつもの店", facility = FacilityLink("g1", name = "施設"), wish = wish))
    val target = StopPlaceTarget.OfStop(pointedStop)

    useCase.saveEdits(
      uuid(1),
      listOf(
        addFacility("g1"),
        TrackEdit.ChangeWish(target, true),
        TrackEdit.ChangeWish(target, false),
        TrackEdit.RenamePlace(target, PlaceName.of("仮")),
        TrackEdit.RenamePlace(target, null),
      ),
    )

    assertEquals(PlaceId(uuid(10)), tracks[uuid(1)]!!.stops.single().placeId)
    assertEquals("いつもの店", places[uuid(10)]!!.name?.value)
    assertEquals(wish, places[uuid(10)]!!.wish)
  }

  @Test
  fun saveEdits_editsOfAnAddedStopThenRemoved_doNotReachThePlaceItJoined() = runTest {
    // 足した施設の場所がもうあり、同じ経路の別の立ち寄りが使っている。足した行を消したら、その行に付けた名前と旗はどこにも入らない。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10), name = "いつもの店", facility = FacilityLink("g1", name = "施設")))
    val target = StopPlaceTarget.OfStop(pointedStop)

    useCase.saveEdits(
      uuid(1),
      listOf(addFacility("g1"), TrackEdit.RenamePlace(target, PlaceName.of("仮")), TrackEdit.ChangeWish(target, true), TrackEdit.RemoveStops(setOf(pointedStop))),
    )

    assertEquals("いつもの店", places[uuid(10)]!!.name?.value)
    assertNull(places[uuid(10)]!!.wish)
  }

  @Test
  fun saveEdits_clearingAnAddedStopsFlag_doesNotCancelTheFlagOfTheRowOnTheSamePlace() = runTest {
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 60))))
    places.put(testPlace(uuid(10), facility = FacilityLink("g1", name = "施設")))
    val target = StopPlaceTarget.OfStop(pointedStop)

    useCase.saveEdits(
      uuid(1),
      listOf(TrackEdit.ChangeWish(StopPlaceTarget.Registered(PlaceId(uuid(10))), true), addFacility("g1"), TrackEdit.ChangeWish(target, true), TrackEdit.ChangeWish(target, false)),
    )

    assertNotNull(places[uuid(10)]!!.wish)
  }

  @Test
  fun saveEdits_flagOnASharedAddedPlace_staysWhenTheOwnerStopIsRemoved() = runTest {
    // 足した A のピンから B を足し、A の行で旗を付けてから A を消した。同じ場所の B が残るので、旗は入る。
    tracks.put(testTrack())
    val b = StopId(uuid(51))

    useCase.saveEdits(
      uuid(1),
      listOf(
        addPointed,
        TrackEdit.AddStops(listOf(NewStop(b, StayPeriod(at(200), at(210)), NewStopPlace.Existing(PlaceId(pointedStop.value))))),
        TrackEdit.ChangeWish(StopPlaceTarget.OfStop(pointedStop), true),
        TrackEdit.RemoveStops(setOf(pointedStop)),
      ),
    )

    assertNotNull(places[tracks[uuid(1)]!!.stops.single().placeId.value]!!.wish)
  }

  @Test
  fun saveEdits_flagTurnedOff_staysOff_whenRemovingAStopRestoresAnEarlierWish() = runTest {
    // 立ち寄り 1 で終わった回があり、その後また行きたいに入れてある。1 を消し、同じ場所の 2 の行で旗を外す。
    tracks.put(testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90), testStop(uuid(2), uuid(10), arrivalMin = 30))))
    places.put(
      testPlace(
        uuid(10),
        wish = Wish(uuid(702), Priority.HIGH, at(200), at(200)),
        fulfillments = listOf(WishFulfillment(uuid(701), Priority.HIGH, at(60), at(90), WishFulfillmentSource.STOP, StopId(uuid(1)))),
      ),
    )

    useCase.saveEdits(uuid(1), listOf(TrackEdit.RemoveStops(setOf(StopId(uuid(1)))), TrackEdit.ChangeWish(StopPlaceTarget.Registered(PlaceId(uuid(10))), false)))

    assertNull(places[uuid(10)]!!.wish)
  }

  @Test
  fun saveEdits_unknownTrack_throws() = runTest {
    val failure = runCatching { useCase.saveEdits(uuid(9), listOf(TrackEdit.Rename("x"))) }.exceptionOrNull()
    assertNotNull(failure)
  }
}
