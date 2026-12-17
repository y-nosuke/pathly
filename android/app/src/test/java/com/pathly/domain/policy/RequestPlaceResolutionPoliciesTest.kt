package com.pathly.domain.policy

import com.pathly.domain.place.FacilityResolution
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.FakePlaceStopsQueries
import com.pathly.domain.place.PlaceCreated
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.place.StopFact
import com.pathly.domain.place.testPlace
import com.pathly.domain.recording.StayPlaceAssigned
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.StopsChanged
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 名前・地域を後で引くよう積むポリシー（→ docs/specs/stops.md の「名前が付く条件」・adr/0014・adr/0029・adr/0074）。
 * 名前は立ち寄り・立ち寄り中に使われた、まだ引いていない場所だけ。地域は作った場所の全部。
 */
class RequestPlaceResolutionPoliciesTest {

  private val places = FakePlaceRepository()
  private val stops = FakePlaceStopsQueries()
  private val outbox = FakeOutbox()
  private val unitOfWork = testUnitOfWork(outbox = outbox)
  private val policies = listOf(RequestPlaceNamePolicy(places, stops), RequestPlaceRegionPolicy())

  /** [event] を受けたことにして、1 つの書き込みの中でポリシーを回す。 */
  private suspend fun dispatch(event: DomainEvent) = unitOfWork.run {
    for (policy in policies) if (policy.handles(event)) policy.on(event, this)
  }

  private fun withStop(id: Uuid) {
    stops.stops[PlaceId(id)] = PlaceStops(listOf(StopFact(StopId(id), Instant.EPOCH)))
  }

  @Test
  fun stopsChanged_defersOnlyUnresolvedPlacesThatStillHaveStops() = runTest {
    places.put(testPlace(uuid(1)))
    places.put(testPlace(uuid(2), resolution = FacilityResolution(Instant.EPOCH)))
    places.put(testPlace(uuid(3)))
    withStop(uuid(1))
    withStop(uuid(2))
    // 場所 3 は立ち寄りが無くなった（付け替えた前の場所）。

    dispatch(StopsChanged(setOf(PlaceId(uuid(1)), PlaceId(uuid(2)), PlaceId(uuid(3)))))

    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(1)))), outbox.pending)
  }

  @Test
  fun stayPlaceAssigned_defersTheStayPlace_unlessAlreadyResolved() = runTest {
    places.put(testPlace(uuid(1)))
    places.put(testPlace(uuid(2), resolution = FacilityResolution(Instant.EPOCH)))

    dispatch(StayPlaceAssigned(TrackId(uuid(1)), PlaceId(uuid(1))))
    dispatch(StayPlaceAssigned(TrackId(uuid(1)), PlaceId(uuid(2))))

    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(1)))), outbox.pending)
    assertEquals(1, outbox.scheduled)
  }

  @Test
  fun placeCreated_defersItsRegion_butNotItsName() = runTest {
    places.put(testPlace(uuid(1)))

    dispatch(PlaceCreated(PlaceId(uuid(1))))

    // 作っただけでは名前を引かない（行きたいに座標だけで登録した場所は、立ち寄るまで引かない → adr/0014）。
    assertEquals(setOf(ResolvePlaceRegion(PlaceId(uuid(1)))), outbox.pending)
  }
}
