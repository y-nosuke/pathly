package com.pathly.domain.usecase

import com.pathly.domain.model.Priority
import com.pathly.domain.model.WishFulfillmentSource
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.testPlace
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.repository.PlanRepository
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
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.ZoneOffset

/** 経路を直す手順（名前・お気に入り・消す）。 */
class TrackEditUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val places = FakePlaceRepository()
  private val planRepository = mockk<PlanRepository>(relaxed = true)
  private val clock = Clock.fixed(at(1000), ZoneOffset.UTC)
  private val recorded = RecordingPolicy()
  private val unitOfWork = testUnitOfWork(ReconcileWishesPolicy(places, TrackBackedPlaceStopsQueries(tracks), clock), recorded)
  private val useCase = TrackEditUseCase(unitOfWork, tracks, planRepository, clock)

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
  fun delete_restoresWishesFinishedByItsStops_andRecomputesThePlan() = runTest {
    // 経路を消すと、その経路の立ち寄りで終わった行きたいが戻る（行を消すのはポリシーの後なので、ポリシーは消える立ち寄りを外して判断する）。
    tracks.put(testTrack(stops = listOf(testStop(1, 10, arrivalMin = 90))))
    places.put(
      testPlace(
        10,
        fulfillments = listOf(WishFulfillment(701, Priority.HIGH, at(60), at(90), WishFulfillmentSource.STOP, StopId(1))),
      ),
    )
    coEvery { planRepository.planIdOfTrack(1L) } returns 5L

    useCase.delete(1L)

    assertNull(tracks[1])
    assertEquals(listOf(TrackDeleted(TrackId(1), setOf(PlaceId(10)), setOf(StopId(1)))), recorded.events.filterIsInstance<TrackDeleted>())
    assertTrue(places[10]!!.fulfillments.isEmpty())
    assertEquals(at(60), places[10]?.wish?.wishedAt)
    coVerifyOrder {
      planRepository.planIdOfTrack(1L)
      planRepository.recomputeAfterTrackDeleted(5L)
    }
  }

  @Test
  fun delete_unknownTrack_isNoOp() = runTest {
    coEvery { planRepository.planIdOfTrack(9L) } returns null
    useCase.delete(9L)
    assertTrue(recorded.events.isEmpty())
    coVerify(exactly = 0) { planRepository.recomputeAfterTrackDeleted(any()) }
  }
}
