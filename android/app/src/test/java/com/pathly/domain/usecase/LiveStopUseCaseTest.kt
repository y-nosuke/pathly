package com.pathly.domain.usecase

import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.MapPoi
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.recording.Recording
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
  private val places = FakePlaceRepository()
  private val recordings = FakeRecordingRepository().apply { put(Recording.start(TrackId(uuid(1)))) }
  private val useCase = LiveStopUseCase(testUnitOfWork(), recordings, testPlaceAllocation(places, clock))

  private suspend fun start(place: StopPlaceChoice) = useCase.start(
    trackId = uuid(1),
    anchorLatitude = 35.0,
    anchorLongitude = 139.0,
    arrivalTime = Date.from(clock.instant()),
    place = place,
  )

  private val stay get() = checkNotNull(recordings[uuid(1)]?.manualStay)

  @Test
  fun newPlace_isRememberedAsCreatedForTheStay_evenWhenTheClockWentBack() = runTest {
    places.put(testPlace(uuid(7), anchor = Coordinate(36.0, 140.0), at = Instant.parse("2026-01-01T00:00:00Z")))

    start(StopPlaceChoice.New("売店"))

    assertEquals(PlaceId(places.created()), stay.placeId)
    assertTrue("この立ち寄り中のために作った（選び直す・やめるときに片付ける）", stay.createdPlace)
    assertEquals("売店", places[places.created()]?.name?.value)
    assertEquals(PlaceSource.USER, places[places.created()]?.source)
  }

  @Test
  fun chosenNearbyPlace_isUsed_andNotRememberedAsCreated() = runTest {
    places.put(testPlace(uuid(7), source = PlaceSource.DETECTED))

    start(StopPlaceChoice.Existing(uuid(7)))

    assertEquals(PlaceId(uuid(7)), stay.placeId)
    assertFalse("前からある場所は、やめても片付けない", stay.createdPlace)
    assertEquals("自分で選んだので自動の回収から守る", PlaceSource.USER, places[uuid(7)]?.source)
  }

  @Test
  fun newPlace_isCreated_evenWithAPlaceWithin30m() = runTest {
    places.put(testPlace(uuid(7), name = "隣の店"))

    start(StopPlaceChoice.New(null))

    assertEquals("近くの場所に寄せず、新しく作る", PlaceId(places.created()), stay.placeId)
    assertTrue(stay.createdPlace)
  }

  @Test
  fun newPlaceName_goesToTheNewPlace_andLeavesTheNearbyPlaceAlone() = runTest {
    places.put(testPlace(uuid(7), name = "隣の店"))

    start(StopPlaceChoice.New("休憩所"))

    assertEquals("休憩所", places[places.created()]?.name?.value)
    assertEquals("近くの登録済みの場所の名前は変わらない", "隣の店", places[uuid(7)]?.name?.value)
  }

  @Test
  fun newPlaceWithoutName_leavesPlaceForAutoNaming() = runTest {
    start(StopPlaceChoice.New(null))

    assertNull("名前も施設も選ばなかったら、検出の立ち寄りと同じく後で自動で名前を引く", places[places.created()]?.resolution)
  }

  @Test
  fun chosenFacility_isLinked_andMarkedResolved() = runTest {
    start(StopPlaceChoice.Facility(PickedFacility.Confirmed("gp-1", "カフェ"), 35.0, 139.0))

    assertEquals(FacilityLink("gp-1", "カフェ"), places[places.created()]?.facility)
    assertEquals(clock.instant(), places[places.created()]?.resolution?.resolvedAt)
  }

  @Test
  fun facilityTappedOnTheMap_startsAtOnce_andIsConfirmedLater() = runTest {
    // 記録中なので通信を待たない。アイコンの ID と名前で始め、確かめる仕事を残す（→ adr/0083）。
    start(StopPlaceChoice.Facility(PickedFacility.OnMap("poi-1", "カフェ"), 35.0, 139.0))

    val place = checkNotNull(places[stay.placeId.value])
    assertEquals(listOf(MapPoi("poi-1", "カフェ")), place.mapPois)
    assertTrue(place.awaitsFacility)
  }

  @Test
  fun facilityTappedOnTheMap_onceKnown_isTheRegisteredPlace() = runTest {
    places.put(testPlace(uuid(7), facility = FacilityLink("gp-1", "カフェ"), mapPois = listOf(MapPoi("poi-1", "カフェ"))))

    start(StopPlaceChoice.Facility(PickedFacility.OnMap("poi-1", "カフェ"), 35.0, 139.0))

    assertEquals(emptyList<Any>(), places.createdIds)
    assertEquals(PlaceId(uuid(7)), stay.placeId)
  }

  @Test
  fun rechoosingTheSamePlace_keepsItMarkedAsCreatedForTheStay() = runTest {
    start(StopPlaceChoice.New("売店"))
    val created = stay.placeId

    // 立ち寄り中の「場所を選び直す」で、今の場所（既定）のまま確定した。
    start(StopPlaceChoice.Existing(created.value))

    assertEquals(created, stay.placeId)
    assertTrue("このために作った場所は、選び直しただけで片付け漏らさない", stay.createdPlace)
  }

  @Test
  fun keepingTheDetectedStaysPlace_leavesItToBeCleanedUp() = runTest {
    // 立ち寄り中の場所が、検出のために作った場所（DETECTED）と同じ状態にある（1 回目で立ち寄り中にし、DETECTED に戻す）。
    places.put(testPlace(uuid(7), source = PlaceSource.DETECTED))
    start(StopPlaceChoice.Existing(uuid(7)))
    places.put(testPlace(uuid(7), source = PlaceSource.DETECTED))

    // 選び直しの既定（いまの場所）のまま確定した。

    start(StopPlaceChoice.Existing(uuid(7)))

    assertEquals(PlaceSource.DETECTED, places[uuid(7)]?.source)
  }

  @Test
  fun newPlaceAtThePointedSpot_isMadeThere_whileLeavingIsJudgedFromWhereYouPressed() = runTest {
    val pointed = Coordinate(35.0005, 139.0005)

    // 場所を選ぶシートで地図の空き地点を指した。
    start(StopPlaceChoice.New(name = null, at = pointed))

    assertEquals(pointed, places[places.created()]?.anchor)
    assertEquals(PlaceId(places.created()), stay.placeId)
    assertNotNull("自分で空き地点を指したので、近くの施設へ自動で紐付けない", places[places.created()]?.resolution)
  }
}
