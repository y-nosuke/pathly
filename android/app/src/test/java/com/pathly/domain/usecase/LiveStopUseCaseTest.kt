package com.pathly.domain.usecase

import com.pathly.domain.model.PlaceSource
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.recording.Recording
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

/**
 * 「今ここを立ち寄り」の場所（→ docs/specs/stops.md の「今ここを立ち寄り」）。場所は手で足す立ち寄りと同じ決め方で確保し、
 * この立ち寄り中のために作ったかを確保の結果で記録の集約に渡す（端末の時計が戻っても見分けを誤らない）。
 */
class LiveStopUseCaseTest {

  // 端末の時計が、前に作った場所の作った日時より前に戻っている。作ったかを時計で見分けると、作ったのに「作っていない」になる。
  private val clock = Clock.fixed(Instant.parse("2020-01-01T00:00:00Z"), ZoneOffset.UTC)
  private val places = FakePlaceRepository(firstId = 100L)
  private val recordings = FakeRecordingRepository().apply { put(Recording.start(TrackId(1))) }
  private val useCase = LiveStopUseCase(testUnitOfWork(), recordings, testPlaceAllocation(places, clock))

  private suspend fun start(name: String? = null, googlePlaceId: String? = null, googleName: String? = null) = useCase.start(
    trackId = 1L,
    anchorLatitude = 35.0,
    anchorLongitude = 139.0,
    arrivalTime = Date.from(clock.instant()),
    latitude = 35.0,
    longitude = 139.0,
    name = name,
    googlePlaceId = googlePlaceId,
    googleName = googleName,
  )

  @Test
  fun newPlace_isRememberedAsCreatedForTheStay_evenWhenTheClockWentBack() = runTest {
    places.put(testPlace(7L, anchor = Coordinate(36.0, 140.0), at = Instant.parse("2026-01-01T00:00:00Z")))

    start(name = "売店")

    val stay = checkNotNull(recordings[1L]?.manualStay)
    assertEquals(PlaceId(100), stay.placeId)
    assertTrue("この立ち寄り中のために作った（選び直す・やめるときに片付ける）", stay.createdPlace)
    assertEquals("売店", places[100L]?.name?.value)
    assertEquals(PlaceSource.USER, places[100L]?.source)
  }

  @Test
  fun nearbyPlace_isReused_andNotRememberedAsCreated() = runTest {
    places.put(testPlace(7L, source = PlaceSource.DETECTED))

    start()

    val stay = checkNotNull(recordings[1L]?.manualStay)
    assertEquals(PlaceId(7), stay.placeId)
    assertFalse("前からある場所は、やめても片付けない", stay.createdPlace)
  }

  @Test
  fun withoutNameOrFacility_leavesPlaceForAutoNaming() = runTest {
    start()

    assertNull("名前も施設も選ばなかったら、検出の立ち寄りと同じく後で自動で名前を引く", places[100L]?.resolution)
  }

  @Test
  fun chosenFacility_isLinked_andMarkedResolved() = runTest {
    start(googlePlaceId = "gp-1", googleName = "カフェ")

    assertEquals(FacilityLink("gp-1", "カフェ"), places[100L]?.facility)
    assertEquals(clock.instant(), places[100L]?.resolution?.resolvedAt)
  }
}
