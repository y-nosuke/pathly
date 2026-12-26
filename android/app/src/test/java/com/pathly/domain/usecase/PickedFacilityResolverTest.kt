package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceSearch
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.FakePlaceSearch
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.track.at
import com.pathly.testing.uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 選んだ施設の引き当て（→ docs/specs/places.md の「登録済みの施設を選んだらその場所を開く」・adr/0083）のうち、待つ時間の上限。 */
class PickedFacilityResolverTest {

  @Test
  fun manyIcons_onAWeakConnection_waitNoLongerThanOneLimitInTotal() = runTest {
    // 1 件目はすぐ返り、2 件目からは返らない。
    val details = FakePlaceSearch().apply { details["poi-1"] = PlaceSearchResult("gp-1", "カフェ", null, null, 35.0, 139.0) }
    val slow = object : PlaceSearch by details {
      override suspend fun fetch(placeId: String): PlaceSearchResult? = details.fetch(placeId) ?: run {
        delay(60_000)
        null
      }
    }
    val icons = (1..5).map { PickedFacility.OnMap("poi-$it", "施設$it") }
    val edit = TrackEdit.AddStops(
      icons.mapIndexed { i, icon ->
        NewStop(StopId(uuid(i + 1)), StayPeriod(at(i * 10L), at(i * 10L + 5)), NewStopPlace.manual(35.0, 139.0, null, icon, pointedOnMap = true))
      },
    )

    val resolved = testFacilityResolver(FakePlaceRepository(), slow).resolveFacilities(listOf(edit))

    assertEquals("間に合ったものだけ使い、残りは後で確かめる", listOf(icons[0]), resolved.keys.toList())
    assertTrue("$currentTime ms 待った", currentTime <= 10_000)
  }
}
