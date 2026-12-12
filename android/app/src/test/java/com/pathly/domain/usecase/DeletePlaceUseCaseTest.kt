package com.pathly.domain.usecase

import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.model.Priority
import com.pathly.domain.place.Wish
import com.pathly.domain.place.testPlace
import com.pathly.domain.plan.testContent
import com.pathly.domain.plan.testItem
import com.pathly.domain.plan.testPlan
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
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

/** 場所を手で消す手順（→ docs/specs/places.md の「消す」・docs/specs/plans.md の「計画で使っている場所」）。 */
class DeletePlaceUseCaseTest {

  private val f = PlaceMergeDeleteFixture()

  @Test
  fun delete_removesThePlaceAndItsPlanItems_withAReasonedVersion() = runTest {
    f.places.put(testPlace(1, wish = Wish(5L, Priority.HIGH, at(60), at(60))))
    f.plans.put(testPlan(5, content = testContent(items = listOf(testItem(1, 0, placeId = 1, id = 1), testItem(1, 1, title = "昼ごはん", id = 2)))))

    val result = f.delete.delete(1L)

    assertTrue(result is DeletePlaceUseCase.Result.Deleted)
    assertNull(f.places[1])
    assertEquals(listOf(2L), f.plans[5]!!.content.items.map { it.id })
    assertEquals(listOf(PlanVersionReason.PLACE_DELETED), f.history.versionsOf(5).map { it.reason })
  }

  @Test
  fun delete_thenUndo_restoresThePlaceAndPlanItems_andRemovesTheVersion() = runTest {
    f.places.put(testPlace(1, name = "カフェ", wish = Wish(5L, Priority.HIGH, at(60), at(60))))
    f.plans.put(testPlan(5, content = testContent(items = listOf(testItem(1, 0, placeId = 1, id = 1), testItem(1, 1, title = "昼ごはん", id = 2)))))
    val before = f.snapshot()

    val deleted = f.delete.delete(1L) as DeletePlaceUseCase.Result.Deleted
    assertTrue(f.delete.undo(deleted.undoToken))

    assertEquals(before, f.snapshot())
    assertTrue(f.history.versionsOf(5).isEmpty())
    assertFalse("取り消しは 1 回だけ", f.delete.undo(deleted.undoToken))
  }

  @Test
  fun delete_placeWithStops_isRefused() = runTest {
    f.places.put(testPlace(1))
    f.tracks.put(testTrack(1, stops = listOf(testStop(1, 1, arrivalMin = 90))))

    assertEquals(DeletePlaceUseCase.Result.HasStops, f.delete.delete(1L))
    assertNotNull(f.places[1])
  }

  @Test
  fun delete_placeHeldByTheStopBeingRecorded_isRefused() = runTest {
    f.places.put(testPlace(1))
    f.recordings.holding(trackId = 3, placeId = 1)

    assertEquals(DeletePlaceUseCase.Result.HasStops, f.delete.delete(1L))
    assertNotNull(f.places[1])
  }

  @Test
  fun delete_missingPlace_isNotFound() = runTest {
    assertEquals(DeletePlaceUseCase.Result.NotFound, f.delete.delete(9L))
  }
}
