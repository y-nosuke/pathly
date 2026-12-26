package com.pathly.presentation.stops

import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GeoBounds
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 場所を選ぶシートの状態（→ docs/specs/stops.md の「場所を選ぶシート」・docs/specs/map.md の「場所を選んでいる間」）。
 * 一覧と地図のタップのどちらからでも、登録済みの場所・施設・新しい場所のどれか 1 つを選ぶ。
 */
class StopPlacePickerStateTest {

  private val origin = Coordinate(35.0, 139.0)
  private val current = place(uuid(1), "いまの店")
  private val luup = place(uuid(2), "LUUP", googlePlaceId = "g-luup")
  private val cafe = PlaceSearchResult("g-cafe", "カフェ", null, null, 35.0002, 139.0)
  private val luupFacility = PlaceSearchResult("g-luup", "LUUP", null, null, 35.0001, 139.0)
  private val cafeIcon = PickedFacility.OnMap("poi-cafe", "カフェ")

  private fun place(id: kotlin.uuid.Uuid, name: String, googlePlaceId: String? = null, lat: Double = 35.0001) = NearbyPlace(id, name, lat, 139.0, distanceMeters = 11.0, googlePlaceId = googlePlaceId)

  private fun opened(current: NearbyPlace? = null) = StopPlacePickerState(origin).apply { open(current) }

  @Test
  fun reassign_opensWithTheCurrentPlaceChosen() {
    val state = opened(current)
    state.onNearbyPlacesLoaded(listOf(current, luup))

    assertEquals(listOf(current, luup), state.places)
    assertEquals(StopPlaceChoice.Existing(uuid(1)), state.toStopPlaceChoice())
  }

  @Test
  fun here_opensWithTheFirstNearbyPlaceChosen_andNothingWhenThereIsNone() {
    val withPlaces = opened().apply { onNearbyPlacesLoaded(listOf(luup)) }
    assertEquals(StopPlaceChoice.Existing(uuid(2)), withPlaces.toStopPlaceChoice())

    val empty = opened().apply { onNearbyPlacesLoaded(emptyList()) }
    assertNull(empty.choice)
    assertEquals(StopPlaceChoice.New(null), empty.toStopPlaceChoice())
  }

  @Test
  fun facilityHeldByAListedPlace_isNotListedTwice() {
    val state = opened().apply {
      onNearbyPlacesLoaded(listOf(luup))
      onFacilitiesLoaded(listOf(luupFacility, cafe))
    }

    // 同じ施設は「登録済み」の行だけにし、「近くの施設」には出さない。
    assertEquals(listOf(cafe.toFacilityOption()), state.facilities)
  }

  @Test
  fun tappingAFacilityOnTheMap_choosesIt_orThePlaceThatHasIt() {
    val state = opened().apply {
      onNearbyPlacesLoaded(listOf(luup))
      onFacilitiesLoaded(emptyList())
    }

    state.pickOnMap(ManualStopTarget(35.0002, 139.0, ManualStopOrigin.Poi(cafeIcon)))
    assertEquals(StopPlaceChoice.Facility(cafeIcon, 35.0002, 139.0), state.toStopPlaceChoice())
    assertEquals(cafeIcon, state.facilityLookup)

    // 一覧の登録済みの場所に付いている施設は、確かめた答えが来たらその場所を選ぶ。施設の行は残さない（同じ場所が 2 行に並ばない）。
    val icon = PickedFacility.OnMap("poi-luup", "LUUP")
    state.pickOnMap(ManualStopTarget(35.0001, 139.0, ManualStopOrigin.Poi(icon)))
    state.onFacilityHolder(icon, luup)
    assertTrue(state.facilities.orEmpty().none { it.facility == icon })
    assertEquals(StopPlaceChoice.Existing(uuid(2)), state.toStopPlaceChoice())
  }

  @Test
  fun facilityHeldByAnUnlistedPlace_switchesToThatPlaceWhenTheLookupAnswers() {
    val state = opened().apply { onNearbyPlacesLoaded(emptyList()) }
    state.chooseFacility(cafe.toFacilityOption())

    val holder = place(uuid(3), "駅前のカフェ", googlePlaceId = "g-cafe", lat = 35.0002)
    state.onFacilityHolder(cafe.toFacilityOption().facility, holder)

    assertNull(state.facilityLookup)
    assertEquals(StopPlaceChoice.Existing(uuid(3)), state.toStopPlaceChoice())
    assertTrue(state.facilities.orEmpty().none { it.facility.lookupId == "g-cafe" })
  }

  @Test
  fun tappingARegisteredMarker_choosesIt_andAddsItToTheList() {
    val state = opened(current).apply { onNearbyPlacesLoaded(emptyList()) }

    state.pickOnMap(ManualStopTarget(35.009, 139.0, ManualStopOrigin.ExistingPlace(uuid(4), "遠くの店")))

    assertEquals(StopPlaceChoice.Existing(uuid(4)), state.toStopPlaceChoice())
    assertEquals(listOf(uuid(1), uuid(4)), state.places.map { it.placeId })
    // 距離は立ち寄りの地点から。
    assertEquals(1000.0, state.places.last().distanceMeters, 5.0)
  }

  @Test
  fun tappingABlankSpot_choosesANewPlaceThere_andAsksAboutAHiddenPlaceNearby() {
    val state = opened(current).apply { onNearbyPlacesLoaded(emptyList()) }
    val point = Coordinate(35.001, 139.001)

    state.pickOnMap(ManualStopTarget(point.latitude, point.longitude, ManualStopOrigin.MapPoint))
    state.newPlaceName = "  友人の家 "
    assertEquals(StopPlaceChoice.New("友人の家", at = point), state.toStopPlaceChoice())
    assertEquals(point, state.pointCheck)

    val hidden = RegisteredPlace(placeId = uuid(5), name = "隠れた場所", latitude = 35.00101, longitude = 139.001)
    state.onPointChecked(point, hidden)
    assertEquals(hidden, state.nearbyPrompt)

    // 紐付けるなら、その場所を選ぶ。
    state.linkNearby()
    assertNull(state.nearbyPrompt)
    assertEquals(StopPlaceChoice.Existing(uuid(5)), state.toStopPlaceChoice())
  }

  @Test
  fun hiddenPlaceAnswer_isIgnoredWhenSomethingElseWasChosenMeanwhile() {
    val state = opened(current).apply { onNearbyPlacesLoaded(emptyList()) }
    val point = Coordinate(35.001, 139.001)
    state.pickOnMap(ManualStopTarget(point.latitude, point.longitude, ManualStopOrigin.MapPoint))
    state.choose(PlaceChoice.Existing(current))

    state.onPointChecked(point, RegisteredPlace(placeId = uuid(5), name = "隠れた場所", latitude = 35.001, longitude = 139.001))

    assertNull(state.nearbyPrompt)
  }

  @Test
  fun searchThisArea_replacesTheListButKeepsTheCurrentAndChosen() {
    val state = opened(current).apply {
      onNearbyPlacesLoaded(listOf(luup))
      onFacilitiesLoaded(listOf(cafe))
    }
    val area = GeoBounds(35.008, 138.99, 35.011, 139.01)
    state.searchArea(area, Coordinate(35.009, 139.0))
    assertNull("引き直している間は施設を読込中にする", state.facilities)

    val far = place(uuid(6), "遠くの店", lat = 35.009)
    val farFacility = PlaceSearchResult("g-far", "遠くの施設", null, null, 35.009, 139.0)
    state.onAreaLoaded(checkNotNull(state.areaRequest), listOf(far), listOf(farFacility))

    assertNull(state.areaRequest)
    assertEquals(listOf(uuid(1), uuid(6)), state.places.map { it.placeId })
    assertEquals(listOf(farFacility.toFacilityOption()), state.facilities)
    // 選んでいたもの（いまの場所）はそのまま。
    assertEquals(StopPlaceChoice.Existing(uuid(1)), state.toStopPlaceChoice())
  }

  @Test
  fun searchThisArea_beforeTheFirstLoadsArrive_isNotOverwrittenByThem() {
    val state = opened(current)
    state.searchArea(GeoBounds(35.008, 138.99, 35.011, 139.01), Coordinate(35.009, 139.0))
    val far = place(uuid(6), "遠くの店", lat = 35.009)
    val farFacility = PlaceSearchResult("g-far", "遠くの施設", null, null, 35.009, 139.0)
    state.onAreaLoaded(checkNotNull(state.areaRequest), listOf(far), listOf(farFacility))

    // 開いたときの読み込み（立ち寄りの地点のまわり）が遅れて届く。
    state.onNearbyPlacesLoaded(listOf(luup))
    state.onFacilitiesLoaded(listOf(cafe))

    assertEquals(listOf(uuid(1), uuid(6)), state.places.map { it.placeId })
    assertEquals(listOf(farFacility.toFacilityOption()), state.facilities)
    assertTrue("確定できる", state.placesLoaded)
  }

  @Test
  fun pickedCoordinate_followsTheChoice() {
    val state = opened(current).apply { onNearbyPlacesLoaded(emptyList()) }
    assertEquals(Coordinate(35.0001, 139.0), state.pickedCoordinate)

    state.chooseNew()
    assertEquals("新しい場所は、指していなければ立ち寄りの地点", origin, state.pickedCoordinate)
  }
}
