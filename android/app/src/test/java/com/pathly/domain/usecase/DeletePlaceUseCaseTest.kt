package com.pathly.domain.usecase

import com.pathly.domain.place.Priority
import com.pathly.domain.place.Wish
import com.pathly.domain.place.testPlace
import com.pathly.domain.plan.PlanVersionReason
import com.pathly.domain.plan.testContent
import com.pathly.domain.plan.testItem
import com.pathly.domain.plan.testPlan
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.track.at
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 場所を手で消す手順（→ docs/specs/places.md の「消す」・docs/specs/plans.md の「計画で使っている場所」）。 */
class DeletePlaceUseCaseTest {

  private val f = PlaceMergeDeleteFixture()

  @Test
  fun delete_removesThePlaceAndItsPlanItems_withAReasonedVersion() = runTest {
    f.places.put(testPlace(uuid(1), wish = Wish(uuid(5), Priority.HIGH, at(60), at(60))))
    f.plans.put(testPlan(uuid(5), content = testContent(items = listOf(testItem(1, 0, placeId = uuid(1), id = uuid(1)), testItem(1, 1, title = "昼ごはん", id = uuid(2))))))

    val result = f.delete.delete(uuid(1))

    assertTrue(result is DeletePlaceUseCase.Result.Deleted)
    assertNull(f.places[uuid(1)])
    assertEquals(listOf(uuid(2)), f.plans[uuid(5)]!!.content.items.map { it.id })
    assertEquals(listOf(PlanVersionReason.PLACE_DELETED), f.history.versionsOf(uuid(5)).map { it.reason })
  }

  @Test
  fun delete_thenUndo_restoresThePlaceAndPlanItems_andRemovesTheVersion() = runTest {
    f.places.put(testPlace(uuid(1), name = "カフェ", wish = Wish(uuid(5), Priority.HIGH, at(60), at(60))))
    f.plans.put(testPlan(uuid(5), content = testContent(items = listOf(testItem(1, 0, placeId = uuid(1), id = uuid(1)), testItem(1, 1, title = "昼ごはん", id = uuid(2))))))
    val before = f.snapshot()

    val deleted = f.delete.delete(uuid(1)) as DeletePlaceUseCase.Result.Deleted
    assertTrue(f.delete.undo(deleted.undoToken))

    assertEquals(before, f.snapshot())
    assertTrue(f.history.versionsOf(uuid(5)).isEmpty())
    assertFalse("取り消しは 1 回だけ", f.delete.undo(deleted.undoToken))
  }

  @Test
  fun delete_placeWithStops_isRefused() = runTest {
    f.places.put(testPlace(uuid(1)))
    f.tracks.put(testTrack(uuid(1), stops = listOf(testStop(uuid(1), uuid(1), arrivalMin = 90))))

    assertEquals(DeletePlaceUseCase.Result.HasStops, f.delete.delete(uuid(1)))
    assertNotNull(f.places[uuid(1)])
  }

  @Test
  fun delete_placeHeldByTheStopBeingRecorded_isRefused() = runTest {
    f.places.put(testPlace(uuid(1)))
    f.recordings.holding(trackId = uuid(3), placeId = uuid(1))

    assertEquals(DeletePlaceUseCase.Result.HasStops, f.delete.delete(uuid(1)))
    assertNotNull(f.places[uuid(1)])
  }

  @Test
  fun delete_missingPlace_isNotFound() = runTest {
    assertEquals(DeletePlaceUseCase.Result.NotFound, f.delete.delete(uuid(9)))
  }
}
