package com.pathly.domain.usecase

import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.Priority
import com.pathly.domain.model.WishFulfillmentSource
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanHistoryWriter
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.plan.PlanStatusTransition
import com.pathly.domain.plan.PlanTrack
import com.pathly.domain.plan.testContent
import com.pathly.domain.plan.testItem
import com.pathly.domain.plan.testPlan
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.policy.UnlinkDeletedTrackPolicy
import com.pathly.domain.recording.FakeRecordingQueries
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.RecordingPolicy
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.TrackDeleted
import com.pathly.domain.track.TrackEdited
import com.pathly.domain.track.at
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
  private val useCase = TrackEditUseCase(unitOfWork, tracks, clock)

  @Test
  fun rename_andFavorite_areSavedWithTrackEdited() = runTest {
    tracks.put(testTrack())

    useCase.rename(1L, "  鎌倉 ")
    useCase.setFavorite(1L, true)

    assertEquals("鎌倉", tracks[1]?.name)
    assertTrue(tracks[1]!!.favorite)
    assertEquals(at(1000), tracks[1]?.updatedAt)
    assertEquals(listOf(TrackEdited(TrackId(1)), TrackEdited(TrackId(1))), recorded.events)
  }

  @Test
  fun delete_restoresWishesFinishedByItsStops_andUnlinksItFromThePlan() = runTest {
    // 経路を消すと、その経路の立ち寄りで終わった行きたいが戻る（行を消すのはポリシーの後なので、ポリシーは消える立ち寄りを外して判断する）。
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    places.put(
      testPlace(
        10,
        fulfillments = listOf(WishFulfillment(701, Priority.HIGH, at(60), at(90), WishFulfillmentSource.STOP, StopId(1))),
      ),
    )
    plans.put(testPlan(5, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(1), PlanTrackSource.START), PlanTrack(TrackId(2), PlanTrackSource.MANUAL))))
    plans.put(testPlan(6, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(3), PlanTrackSource.START))))

    useCase.delete(1L)

    assertNull(tracks[1])
    assertEquals(listOf(TrackDeleted(TrackId(1), setOf(PlaceId(10)), setOf(StopId(1)))), recorded.events.filterIsInstance<TrackDeleted>())
    assertTrue(places[10]!!.fulfillments.isEmpty())
    assertEquals(at(60), places[10]?.wish?.wishedAt)
    // 計画から結び付きが外れる。ほかの経路が残っていれば旅行中のまま。
    assertEquals(listOf(TrackId(2)), plans[5]!!.tracks.map { it.trackId })
    assertEquals(PlanStatus.TRAVELING, plans[5]!!.status)
    assertTrue(planHistory.statusChangesOf(5).isEmpty())
  }

  @Test
  fun delete_theLastLinkedTrack_returnsThePlanToPlanning_withTheReason() = runTest {
    tracks.put(testTrack())
    plans.put(testPlan(5, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(1), PlanTrackSource.START))))

    useCase.delete(1L)

    assertTrue(plans[5]!!.tracks.isEmpty())
    assertEquals(PlanStatus.PLANNING, plans[5]!!.status)
    assertEquals(listOf(PlanStatusTransition(PlanStatus.PLANNING, PlanStatusReason.TRACK_DELETED, at(1000))), planHistory.statusChangesOf(5).map { it.transition })
  }

  @Test
  fun stopChanges_doNotTouchThePlan() = runTest {
    // 自動の状態は結び付きだけで決まる（→ adr/0060）。立ち寄りの変化（StopsChanged）では計画を読みも書きもしない。
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    plans.put(testPlan(5, status = PlanStatus.TRAVELING, tracks = listOf(PlanTrack(TrackId(1), PlanTrackSource.START))))
    val before = plans[5]!!

    StopEditUseCase(unitOfWork, tracks, places, testPlaceAllocation(places, clock), StopEditUseCaseTest.FakeStopPlaces(), clock).delete(1L, listOf(1L))

    assertEquals(before.tracks, plans[5]!!.tracks)
    assertEquals(PlanStatus.TRAVELING, plans[5]!!.status)
    assertTrue(planHistory.statusChangesOf(5).isEmpty())
  }

  @Test
  fun delete_recyclesDetectedPlacesNoLongerUsed_keepsTheOthers() = runTest {
    // 経路を消すと、その経路にしか立ち寄りの無い検出由来の場所は回収される（→ docs/specs/places.md の「消す」）。
    // 自分で作った場所・ほかの経路でも立ち寄った場所・計画に入れた場所は残る。
    tracks.put(testTrack(1, stops = listOf(testStop(1, 10, arrivalMin = 90), testStop(2, 20, arrivalMin = 120), testStop(3, 30, arrivalMin = 150), testStop(4, 40, arrivalMin = 180))))
    tracks.put(testTrack(2, stops = listOf(testStop(5, 20, arrivalMin = 300))))
    places.put(testPlace(10, source = PlaceSource.DETECTED))
    places.put(testPlace(20, source = PlaceSource.DETECTED))
    places.put(testPlace(30, source = PlaceSource.USER))
    places.put(testPlace(40, source = PlaceSource.DETECTED))
    plans.put(testPlan(5, content = testContent(items = listOf(testItem(1, 0, placeId = 40)))))

    useCase.delete(1L)

    assertNull("この経路にしか立ち寄りの無い検出由来の場所は回収する", places[10])
    assertNotNull("ほかの経路でも立ち寄った場所は残す", places[20])
    assertNotNull("自分で作った場所は残す", places[30])
    assertNotNull("計画に入れた場所は残す", places[40])
  }

  @Test
  fun delete_keepsThePlaceHeldByTheStopBeingRecorded() = runTest {
    // 記録中の滞在が覚えている場所（近くの場所を使い回した）は、立ち寄りの行がまだ無くても回収しない。
    tracks.put(testTrack(1, stops = listOf(testStop(1, 10, arrivalMin = 90))))
    places.put(testPlace(10, source = PlaceSource.DETECTED))
    recordings.holding(trackId = 2, placeId = 10)

    useCase.delete(1L)

    assertNotNull(places[10])
  }

  @Test
  fun bakeDistance_andRename_atTheSameTime_keepBothValues() = runTest {
    // 記録を終える手順が総移動距離を書くのと、経路の名前を変えるのが重なっても、どちらも経路の集約を丸ごと読み書きするので、
    // Unit of Work のロックで順に行われ、どちらの値も残る（列ごとの書き込みが丸ごとの保存で消えない）。
    tracks.put(testTrack(recording = true))

    listOf(
      async { useCase.bakeDistance(1L, 1234.5) },
      async { useCase.rename(1L, "鎌倉") },
    ).awaitAll()

    val track = tracks[1]!!
    assertEquals(1234.5, track.totalDistanceMeters!!, 0.0)
    assertEquals("鎌倉", track.name)
  }

  @Test
  fun delete_unknownTrack_isNoOp() = runTest {
    useCase.delete(9L)
    assertTrue(recorded.events.isEmpty())
  }
}
