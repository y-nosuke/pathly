package com.pathly.domain.usecase

import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityResolution
import com.pathly.domain.place.FakePlaceSearch
import com.pathly.domain.place.MapPoi
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.Wish
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlace
import com.pathly.domain.plan.PlanVersionReason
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
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * 場所をまとめる手順（→ adr/0037・docs/specs/places.md の「手で場所をまとめる」）。立ち寄り・計画の行の付け替え、付け替えた立ち寄りからの
 * 行きたいの見直し、記録中の滞在の差し替え、取り消しの往復、ポリシーの順番に頼らないことを確かめる。
 */
class MergePlacesUseCaseTest {

  /** 消える場所 2（行きたい・施設・立ち寄り 2 件・計画の行）と、残る場所 1（立ち寄り 1 件）。 */
  private fun PlaceMergeDeleteFixture.given() {
    places.put(testPlace(uuid(1), name = "本店"))
    places.put(testPlace(uuid(2), name = "カフェ", wish = Wish(uuid(5), Priority.HIGH, at(60), at(60)), facility = FacilityLink("gp-1", "カフェ")))
    tracks.put(testTrack(uuid(1), stops = listOf(testStop(uuid(1), uuid(2), arrivalMin = 90), testStop(uuid(2), uuid(1), arrivalMin = 120))))
    tracks.put(testTrack(uuid(2), stops = listOf(testStop(uuid(3), uuid(2), arrivalMin = 300))))
    plans.put(testPlan(uuid(5), content = testContent(items = listOf(testItem(1, 0, placeId = uuid(2), id = uuid(1)), testItem(1, 1, placeId = uuid(1), id = uuid(2))))))
    recordings.holding(trackId = uuid(3), placeId = uuid(2))
  }

  @Test
  fun merge_repointsStopsAndPlanItems_reconcilesTheWish_andReplacesTheLiveStop() = runTest {
    val f = PlaceMergeDeleteFixture().apply { given() }

    assertNotNull(f.merge.merge(uuid(2), uuid(1)))

    assertNull(f.places[uuid(2)])
    assertEquals(listOf(PlaceId(uuid(1)), PlaceId(uuid(1))), f.tracks.loadStopsOf(uuid(1)).map { it.placeId })
    assertEquals(listOf(PlaceId(uuid(1))), f.tracks.loadStopsOf(uuid(2)).map { it.placeId })
    val into = f.places[uuid(1)]!!
    assertEquals("本店", into.name?.value)
    assertEquals("gp-1", into.facility?.googlePlaceId)
    // 引き継いだ行きたいは、付け替えた立ち寄り（入れた後の最初の到着）で終わる（→ adr/0036）。
    assertNull(into.wish)
    assertEquals(listOf(StopId(uuid(1))), into.fulfillments.map { it.stopId })
    assertEquals(listOf(PlaceId(uuid(1)), PlaceId(uuid(1))), f.plans[uuid(5)]!!.content.items.map { it.placeId })
    assertEquals(listOf(PlanVersionReason.PLACE_MERGED), f.history.versionsOf(uuid(5)).map { it.reason })
    assertEquals(setOf(PlaceId(uuid(1))), f.recordings[uuid(3)]?.heldPlaces)
  }

  @Test
  fun merge_thenUndo_restoresPlacesStopsPlanAndLiveStop_andRemovesTheVersion() = runTest {
    val f = PlaceMergeDeleteFixture().apply { given() }
    val before = f.snapshot()

    val token = f.merge.merge(uuid(2), uuid(1))!!
    assertTrue(f.merge.undo(token))

    assertEquals(before, f.snapshot())
    assertTrue(f.history.versionsOf(uuid(5)).isEmpty())
    assertEquals(setOf(PlaceId(uuid(2))), f.recordings[uuid(3)]?.heldPlaces)
    assertFalse("取り消しは 1 回だけ", f.merge.undo(token))
  }

  @Test
  fun merge_withoutTheRepointPolicy_failsOnTheForeignKey() = runTest {
    // 立ち寄りの付け替えが漏れたら、場所の行を消すところで外部キーの違反になる（本物は全部戻る → UnitOfWorkRoomTest）。
    val f = PlaceMergeDeleteFixture(without = setOf(RepointMergedPlaceStopsPolicy::class.java)).apply { given() }

    val error = runCatching { f.merge.merge(uuid(2), uuid(1)) }.exceptionOrNull()

    assertTrue("外部キーの違反で落ちる（実際は $error）", error is IllegalStateException)
  }

  @Test
  fun merge_resultDoesNotDependOnPolicyOrder() = runTest {
    val forward = PlaceMergeDeleteFixture().apply { given() }
    val reversed = PlaceMergeDeleteFixture(order = { it.reversed() }).apply { given() }

    forward.merge.merge(uuid(2), uuid(1))
    reversed.merge.merge(uuid(2), uuid(1))

    assertEquals(forward.snapshot(), reversed.snapshot())
  }

  @Test
  fun merge_samePlaceOrMissing_writesNothing() = runTest {
    val f = PlaceMergeDeleteFixture().apply { given() }
    val before = f.snapshot()

    assertNull(f.merge.merge(uuid(1), uuid(1)))
    assertNull(f.merge.merge(uuid(9), uuid(1)))
    assertNull(f.merge.merge(uuid(2), uuid(9)))

    assertEquals(before, f.snapshot())
    assertEquals(0, f.places.saveCount)
  }

  @Test
  fun mergeWithoutAsking_onlyMergesPlacesWithoutContentOutsidePlans() = runTest {
    val f = PlaceMergeDeleteFixture()
    f.places.put(testPlace(uuid(1)))
    f.places.put(testPlace(uuid(2)))
    f.places.put(testPlace(uuid(3), name = "いつもの神社"))
    f.places.put(testPlace(uuid(4)))
    f.plans.put(testPlan(uuid(5), content = testContent(items = listOf(testItem(1, 0, placeId = uuid(4))))))
    f.tracks.put(testTrack(uuid(1), stops = listOf(testStop(uuid(1), uuid(2), arrivalMin = 90))))

    assertTrue(f.unitOfWork.run { f.merge.mergeWithoutAsking(this, uuid(2), uuid(1)) })
    assertFalse("名前を付けた場所は聞く", f.unitOfWork.run { f.merge.mergeWithoutAsking(this, uuid(3), uuid(1)) })
    assertFalse("計画に入れた場所は聞く", f.unitOfWork.run { f.merge.mergeWithoutAsking(this, uuid(4), uuid(1)) })

    assertNull(f.places[uuid(2)])
    assertEquals(PlaceId(uuid(1)), f.tracks.loadStopsOf(uuid(1)).single().placeId)
    assertNotNull(f.places[uuid(3)])
    assertNotNull(f.places[uuid(4)])
  }

  // ---- まだ確かめていない施設（→ adr/0083） ----

  @Test
  fun merge_takesOverTheFacilityStillToBeConfirmed() = runTest {
    val f = PlaceMergeDeleteFixture()
    f.places.put(testPlace(uuid(1), name = "いつもの店", resolution = FacilityResolution(Instant.EPOCH)))
    f.places.put(testPlace(uuid(2), mapPois = listOf(MapPoi("poi-1", "カフェ"))))

    f.merge.merge(fromPlaceId = uuid(2), intoPlaceId = uuid(1))

    assertTrue(f.places[uuid(1)]!!.awaitsFacility)
    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(1)))), f.outbox.pending)
  }

  @Test
  fun merge_keepsTheDecisionToStaySeparate() = runTest {
    val f = PlaceMergeDeleteFixture()
    val separate = FacilityResolution(Instant.EPOCH, keptSeparate = true)
    f.places.put(testPlace(uuid(1), resolution = separate))
    f.places.put(testPlace(uuid(2), mapPois = listOf(MapPoi("poi-1", "カフェ"))))

    f.merge.merge(fromPlaceId = uuid(2), intoPlaceId = uuid(1))

    assertEquals(separate, f.places[uuid(1)]!!.resolution)
    assertTrue(f.outbox.pending.isEmpty())
  }

  @Test
  fun tappingAnIconRightAfterMerging_doesNotSpoilTheUndo() = runTest {
    val f = PlaceMergeDeleteFixture()
    f.places.put(testPlace(uuid(1), facility = FacilityLink("gp-1", "カフェ")))
    f.places.put(testPlace(uuid(2), name = "カフェの入口"))
    val search = FakePlaceSearch().apply { details["poi-1"] = PlaceSearchResult("gp-1", "カフェ", null, null, 35.0, 139.0) }
    val facilities = testFacilityResolver(f.places, search, f.unitOfWork)
    val token = f.merge.merge(fromPlaceId = uuid(2), intoPlaceId = uuid(1))!!

    assertEquals(PlaceId(uuid(1)), facilities.findHolder(PickedFacility.OnMap("poi-1", "カフェ")))

    assertTrue(f.merge.undo(token))
    assertNotNull(f.places[uuid(2)])
  }
}
