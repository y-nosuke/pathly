package com.pathly.domain.usecase

import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.model.Priority
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.Wish
import com.pathly.domain.place.testPlace
import com.pathly.domain.plan.testContent
import com.pathly.domain.plan.testItem
import com.pathly.domain.plan.testPlan
import com.pathly.domain.policy.RepointMergedPlaceStopsPolicy
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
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

/**
 * 場所をまとめる手順（→ adr/0037・docs/specs/places.md の「手で場所をまとめる」）。立ち寄り・計画の行の付け替え、付け替えた立ち寄りからの
 * 行きたいの見直し、記録中の滞在の差し替え、取り消しの往復、ポリシーの順番に頼らないことを確かめる。
 */
class MergePlacesUseCaseTest {

  /** 消える場所 2（行きたい・施設・立ち寄り 2 件・計画の行）と、残る場所 1（立ち寄り 1 件）。 */
  private fun PlaceMergeDeleteFixture.given() {
    places.put(testPlace(1, name = "本店"))
    places.put(testPlace(2, name = "カフェ", wish = Wish(5L, Priority.HIGH, at(60), at(60)), facility = FacilityLink("gp-1", "カフェ")))
    tracks.put(testTrack(1, stops = listOf(testStop(1, 2, arrivalMin = 90), testStop(2, 1, arrivalMin = 120))))
    tracks.put(testTrack(2, stops = listOf(testStop(3, 2, arrivalMin = 300))))
    plans.put(testPlan(5, content = testContent(items = listOf(testItem(1, 0, placeId = 2, id = 1), testItem(1, 1, placeId = 1, id = 2)))))
    liveStops.live[TrackId(3)] = PlaceId(2)
  }

  @Test
  fun merge_repointsStopsAndPlanItems_reconcilesTheWish_andReplacesTheLiveStop() = runTest {
    val f = PlaceMergeDeleteFixture().apply { given() }

    assertNotNull(f.merge.merge(2L, 1L))

    assertNull(f.places[2])
    assertEquals(listOf(PlaceId(1), PlaceId(1)), f.tracks.stopsOf(1).map { it.placeId })
    assertEquals(listOf(PlaceId(1)), f.tracks.stopsOf(2).map { it.placeId })
    val into = f.places[1]!!
    assertEquals("本店", into.name?.value)
    assertEquals("gp-1", into.facility?.googlePlaceId)
    // 引き継いだ行きたいは、付け替えた立ち寄り（入れた後の最初の到着）で終わる（→ adr/0036）。
    assertNull(into.wish)
    assertEquals(listOf(StopId(1)), into.fulfillments.map { it.stopId })
    assertEquals(listOf(PlaceId(1), PlaceId(1)), f.plans[5]!!.content.items.map { it.placeId })
    assertEquals(listOf(PlanVersionReason.PLACE_MERGED), f.history.versionsOf(5).map { it.reason })
    assertEquals(PlaceId(1), f.liveStops.live[TrackId(3)])
  }

  @Test
  fun merge_thenUndo_restoresPlacesStopsPlanAndLiveStop_andRemovesTheVersion() = runTest {
    val f = PlaceMergeDeleteFixture().apply { given() }
    val before = f.snapshot()

    val token = f.merge.merge(2L, 1L)!!
    assertTrue(f.merge.undo(token))

    assertEquals(before, f.snapshot())
    assertTrue(f.history.versionsOf(5).isEmpty())
    assertEquals(PlaceId(2), f.liveStops.live[TrackId(3)])
    assertFalse("取り消しは 1 回だけ", f.merge.undo(token))
  }

  @Test
  fun merge_withoutTheRepointPolicy_failsOnTheForeignKey() = runTest {
    // 立ち寄りの付け替えが漏れたら、場所の行を消すところで外部キーの違反になる（本物は全部戻る → UnitOfWorkRoomTest）。
    val f = PlaceMergeDeleteFixture(without = setOf(RepointMergedPlaceStopsPolicy::class.java)).apply { given() }

    val error = runCatching { f.merge.merge(2L, 1L) }.exceptionOrNull()

    assertTrue("外部キーの違反で落ちる（実際は $error）", error is IllegalStateException)
    assertEquals("コミットしないので記録中の滞在は差し替えない", PlaceId(2), f.liveStops.live[TrackId(3)])
  }

  @Test
  fun merge_resultDoesNotDependOnPolicyOrder() = runTest {
    val forward = PlaceMergeDeleteFixture().apply { given() }
    val reversed = PlaceMergeDeleteFixture(order = { it.reversed() }).apply { given() }

    forward.merge.merge(2L, 1L)
    reversed.merge.merge(2L, 1L)

    assertEquals(forward.snapshot(), reversed.snapshot())
  }

  @Test
  fun merge_samePlaceOrMissing_writesNothing() = runTest {
    val f = PlaceMergeDeleteFixture().apply { given() }
    val before = f.snapshot()

    assertNull(f.merge.merge(1L, 1L))
    assertNull(f.merge.merge(9L, 1L))
    assertNull(f.merge.merge(2L, 9L))

    assertEquals(before, f.snapshot())
    assertEquals(0, f.places.saveCount)
  }

  @Test
  fun mergeWithoutAsking_onlyMergesPlacesWithoutContentOutsidePlans() = runTest {
    val f = PlaceMergeDeleteFixture()
    f.places.put(testPlace(1))
    f.places.put(testPlace(2))
    f.places.put(testPlace(3, name = "いつもの神社"))
    f.places.put(testPlace(4))
    f.plans.put(testPlan(5, content = testContent(items = listOf(testItem(1, 0, placeId = 4)))))
    f.tracks.put(testTrack(1, stops = listOf(testStop(1, 2, arrivalMin = 90))))

    assertTrue(f.unitOfWork.run { f.merge.mergeWithoutAsking(this, 2L, 1L) })
    assertFalse("名前を付けた場所は聞く", f.unitOfWork.run { f.merge.mergeWithoutAsking(this, 3L, 1L) })
    assertFalse("計画に入れた場所は聞く", f.unitOfWork.run { f.merge.mergeWithoutAsking(this, 4L, 1L) })

    assertNull(f.places[2])
    assertEquals(PlaceId(1), f.tracks.stopsOf(1).single().placeId)
    assertNotNull(f.places[3])
    assertNotNull(f.places[4])
  }
}
