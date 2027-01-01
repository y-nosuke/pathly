package com.pathly.presentation.history

import com.pathly.domain.place.PickedFacility
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopView
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.presentation.stops.ManualStopOrigin
import com.pathly.presentation.stops.ManualStopTarget
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/**
 * 経路詳細で場所を選び直している間の地図のタップ（→ docs/specs/map.md の「場所を選んでいる間」）。
 * タップしたものはシートで選ぶだけで、立ち寄りを足すシートや場所シートには替わらない。
 */
class TrackDetailPlacePickTest {

  private val stop = StopView(
    id = uuid(1),
    place = PlaceView(
      id = uuid(10),
      name = "隣の店",
      latitude = 35.0,
      longitude = 139.0,
      note = null,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    trackId = uuid(9),
    arrivalTime = Date(1_000),
    departureTime = Date(2_000),
  )

  @Test
  fun reassign_opensThePickerOnTheStop_withTheMapTapsChoosingInTheSheet() {
    val state = TrackDetailScreenState()
    state.reassign(stop)

    assertTrue(state.manualMode)
    assertEquals(ManualStopOrigin.ReassignStop::class, state.manualPick?.origin?.let { it::class })
    val picker = checkNotNull(state.placePicker)

    // 地図の施設をタップ → シートでその施設を選ぶ（立ち寄りを足すシートに替わらない）。
    state.pickManual(ManualStopTarget(35.001, 139.0, ManualStopOrigin.Poi(PickedFacility.OnMap("g-book", "本屋"))))

    assertEquals(ManualStopOrigin.ReassignStop::class, state.manualPick?.origin?.let { it::class })
    assertEquals(StopPlaceChoice.Facility(PickedFacility.OnMap("g-book", "本屋"), 35.001, 139.0), picker.toStopPlaceChoice())
  }

  // ピンのタップは見るだけ（→ docs/specs/map.md の「通常モード」）。同じピンを押し直しても、行へ送る合図が出る。
  @Test
  fun tappingAStopPin_highlightsItsRow_withoutOpeningThePicker() {
    val state = TrackDetailScreenState()

    state.highlightStop(stop)
    val first = state.highlightNonce
    state.highlightStop(stop)

    assertEquals(stop.id, state.highlightedStopId)
    assertEquals(first + 1, state.highlightNonce)
    assertFalse(state.manualMode)
    assertNull(state.placePicker)
  }

  @Test
  fun cancellingThePicker_leavesTheManualModeAltogether() {
    val state = TrackDetailScreenState()
    state.reassign(stop)

    state.cancelManualPick()

    assertFalse(state.manualMode)
    assertNull(state.manualPick)
    assertNull(state.placePicker)
  }
}
