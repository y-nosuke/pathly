package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.place.testPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.uuid.Uuid

/**
 * 地域の解決（→ docs/specs/places.md の「一覧と詳細」・adr/0029・adr/0074）。Geocoder は偽物（[FakeLookup]）。
 */
class ResolvePlaceRegionUseCaseTest {

  private val now = Instant.parse("2026-12-13T03:00:00Z")
  private val places = FakePlaceRepository()
  private val outbox = FakeOutbox()
  private val lookup = FakeLookup()
  private val useCase = ResolvePlaceRegionUseCase(testUnitOfWork(outbox = outbox), places, lookup, Clock.fixed(now, ZoneOffset.UTC))
  private val tokyo = PlaceRegion("JP", "東京都", "千代田区")

  private class FakeLookup : PlaceRegionLookup {
    var result: PlaceRegionLookup.Result = PlaceRegionLookup.Result.Failed
    var calls = 0
    var during: () -> Unit = {}

    override suspend fun lookup(at: Coordinate): PlaceRegionLookup.Result {
      calls++
      during()
      return result
    }
  }

  private suspend fun pendingPlace(id: Uuid) {
    places.put(testPlace(id))
    outbox.add(listOf(ResolvePlaceRegion(PlaceId(id))))
  }

  @Test
  fun placeWithoutRegion_getsItsRegionLater() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceRegionLookup.Result.Found(tokyo)

    assertEquals(ResolvePlaceRegionUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertEquals(tokyo, places[uuid(1)]?.region?.region)
    assertEquals(now, places[uuid(1)]?.region?.resolvedAt)
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun failed_writesNothing_andKeepsTheEvent() = runTest {
    pendingPlace(uuid(1))

    assertEquals(ResolvePlaceRegionUseCase.Outcome.FAILED, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertNull(places[uuid(1)]?.region)
    assertEquals(setOf(ResolvePlaceRegion(PlaceId(uuid(1)))), outbox.pending)
  }

  @Test
  fun unavailable_writesNothing_andKeepsTheEvent() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceRegionLookup.Result.Unavailable

    assertEquals(ResolvePlaceRegionUseCase.Outcome.UNAVAILABLE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertEquals(setOf(ResolvePlaceRegion(PlaceId(uuid(1)))), outbox.pending)
  }

  @Test
  fun alreadyResolved_doesNotLookUpAgain() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceRegionLookup.Result.Found(PlaceRegion.UNKNOWN)
    useCase.resolveDeferred(PlaceId(uuid(1)))

    // 分からない地域でも、引いたことにして引き直さない。
    outbox.add(listOf(ResolvePlaceRegion(PlaceId(uuid(1)))))
    assertEquals(ResolvePlaceRegionUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertEquals(1, lookup.calls)
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun placeDeletedWhileLookingUp_endsNormally() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceRegionLookup.Result.Found(tokyo)
    lookup.during = { places.remove(PlaceId(uuid(1))) }

    assertEquals(ResolvePlaceRegionUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertNull(places[uuid(1)])
  }
}
