package com.pathly.domain.track

import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.testing.uuid
import com.pathly.testing.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 経路の集約の決まり（→ docs/specs/stops.md の「直す」「消す」・docs/designs/domain-model.md の「経路」）。 */
class TrackTest {

  private fun Track.events() = pullEvents()

  // ---- 足す ----

  @Test
  fun addStop_appendsWithNewId_andReportsThePlace() {
    val track = testTrack()
    track.addStop(PlaceId(uuid(5)), StayPeriod(at(10), at(20)), Note.of(" メモ "), at(30))

    val stop = track.stops.single()
    assertEquals("足すときに id を振る（→ adr/0077）", 7, stop.id.value.version)
    assertEquals(PlaceId(uuid(5)), stop.placeId)
    assertEquals("メモ", stop.note?.value)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(5))))), track.events())
  }

  @Test
  fun addStop_sameArrivalAndDeparture_isAllowed() {
    // 押してすぐ離れた「今ここを立ち寄り」（→ docs/specs/stops.md）。
    val track = testTrack()
    track.addStop(PlaceId(uuid(5)), StayPeriod(at(10), at(10)), null, at(10))
    assertEquals(1, track.stops.size)
  }

  // ---- 消す ----

  @Test
  fun removeStops_removesOnlyGivenIds_andReportsTheirPlaces() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0), testStop(uuid(2), uuid(20), 30), testStop(uuid(3), uuid(20), 60)))

    val removed = track.removeStops(listOf(StopId(uuid(1)), StopId(uuid(2)), StopId(uuid(99))))

    assertEquals(listOf(StopId(uuid(1)), StopId(uuid(2))), removed.map { it.id })
    assertEquals(listOf(StopId(uuid(3))), track.stops.map { it.id })
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10)), PlaceId(uuid(20))))), track.events())
  }

  @Test
  fun removeStops_unknownIds_changesNothing() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0)))
    assertTrue(track.removeStops(listOf(StopId(uuid(99)))).isEmpty())
    assertEquals(1, track.stops.size)
    assertTrue(track.events().isEmpty())
  }

  // ---- まとめる ----

  @Test
  fun mergeStops_keepsEarliest_coversWholeRange_andJoinsNotesInArrivalOrder() {
    val track = testTrack(
      stops = listOf(
        testStop(uuid(2), uuid(10), arrivalMin = 30, departureMin = 50, note = "後"),
        testStop(uuid(1), uuid(10), arrivalMin = 0, departureMin = 20, note = "先"),
        testStop(uuid(3), uuid(10), arrivalMin = 40, departureMin = 45),
      ),
    )

    val merge = track.mergeStops(listOf(StopId(uuid(1)), StopId(uuid(2)), StopId(uuid(3))))!!

    assertEquals(StopId(uuid(1)), merge.survivorId)
    assertEquals(setOf(StopId(uuid(2)), StopId(uuid(3))), merge.absorbedIds)
    assertEquals(3, merge.count)
    val survivor = track.stops.single()
    assertEquals(StayPeriod(at(0), at(50)), survivor.period)
    assertEquals("先\n後", survivor.note?.value)
    assertEquals(
      listOf(StopsChanged(setOf(PlaceId(uuid(10)))), StopsMerged(StopId(uuid(1)), setOf(StopId(uuid(2)), StopId(uuid(3))))),
      track.events(),
    )
  }

  @Test
  fun mergeStops_differentPlaces_isRefused() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0), testStop(uuid(2), uuid(20), 30)))
    assertNull(track.mergeStops(listOf(StopId(uuid(1)), StopId(uuid(2)))))
    assertEquals(2, track.stops.size)
    assertTrue(track.events().isEmpty())
  }

  @Test
  fun mergeStops_singleStop_isRefused() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0), testStop(uuid(2), uuid(10), 30)))
    assertNull(track.mergeStops(listOf(StopId(uuid(1)))))
    assertTrue(track.events().isEmpty())
  }

  @Test
  fun mergeStops_withIdNotOnThisTrack_isRefused() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0), testStop(uuid(2), uuid(10), 30)))
    assertNull(track.mergeStops(listOf(StopId(uuid(1)), StopId(uuid(2)), StopId(uuid(99)))))
    assertEquals(2, track.stops.size)
    assertTrue(track.events().isEmpty())
  }

  // ---- 付け替える・期間・メモ ----

  @Test
  fun reassignStop_reportsBothOldAndNewPlace() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0)))

    assertEquals(PlaceId(uuid(10)), track.reassignStop(StopId(uuid(1)), PlaceId(uuid(20))))

    assertEquals(PlaceId(uuid(20)), track.stops.single().placeId)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(10)), PlaceId(uuid(20))))), track.events())
  }

  @Test
  fun reassignStop_samePlace_isNoOp() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0)))
    assertNull(track.reassignStop(StopId(uuid(1)), PlaceId(uuid(10))))
    assertTrue(track.events().isEmpty())
  }

  @Test
  fun changeStopPeriod_rewritesOnlyThatStop_andReportsThePlace() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0), testStop(uuid(2), uuid(20), 30)))

    track.changeStopPeriod(StopId(uuid(2)), StayPeriod(at(25), at(70)))

    assertEquals(StayPeriod(at(25), at(70)), track.stops.first { it.id == StopId(uuid(2)) }.period)
    assertEquals(StayPeriod(at(0), at(10)), track.stops.first { it.id == StopId(uuid(1)) }.period)
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(20))))), track.events())
  }

  @Test
  fun editStopNote_doesNotReportStopsChanged() {
    // メモは立ち寄りの事実（どこにいつ着いたか）を変えないので、行きたいの見直しは要らない。
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0)))
    track.editStopNote(StopId(uuid(1)), Note.of("  夕飯  "))
    assertEquals("夕飯", track.stops.single().note?.value)
    assertTrue(track.events().isEmpty())
  }

  // ---- 経路 ----

  @Test
  fun rename_trimsAndBlankMeansUnnamed() {
    val track = testTrack(name = "前")
    track.rename("  鎌倉  ", at(1))
    assertEquals("鎌倉", track.name)
    track.rename("   ", at(2))
    assertNull(track.name)
    assertEquals(at(2), track.updatedAt)
    assertEquals(listOf(TrackEdited(TrackId(uuid(1))), TrackEdited(TrackId(uuid(1)))), track.events())
  }

  @Test
  fun rename_sameName_isNoOp() {
    val track = testTrack(name = "鎌倉")
    track.rename("鎌倉 ", at(1))
    assertEquals(T0, track.updatedAt)
    assertTrue(track.events().isEmpty())
  }

  @Test
  fun changeFavorite_reportsTrackEdited() {
    val track = testTrack()
    track.changeFavorite(true, at(1))
    track.changeFavorite(true, at(2))
    assertTrue(track.favorite)
    assertEquals(listOf(TrackEdited(TrackId(uuid(1)))), track.events())
  }

  @Test
  fun start_thenFinish_closesOnce() {
    val track = Track.start(T0)
    assertTrue(track.recording)
    assertEquals("始めるときに id を振る（→ adr/0077）", 7, track.id.value.version)

    val saved = testTrack(recording = true)
    saved.finish(at(90), at(91))
    saved.finish(at(120), at(121))

    assertFalse(saved.recording)
    assertEquals("2 回目は何もしない", at(90), saved.endTime)
    assertEquals(listOf(TrackFinalized(TrackId(uuid(1)))), saved.events())
  }

  @Test
  fun bakeDistance_keepsName() {
    val track = testTrack(name = "鎌倉")
    track.bakeDistance(1234.5)
    assertEquals(1234.5, track.totalDistanceMeters!!, 0.0)
    assertEquals("鎌倉", track.name)
  }

  @Test
  fun delete_reportsPlacesAndStopsThatGoAway() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), 0), testStop(uuid(2), uuid(20), 30), testStop(uuid(3), uuid(10), 60)))
    track.delete()
    assertEquals(
      listOf(TrackDeleted(TrackId(uuid(1)), setOf(PlaceId(uuid(10)), PlaceId(uuid(20))), setOf(StopId(uuid(1)), StopId(uuid(2)), StopId(uuid(3))))),
      track.events(),
    )
  }

  @Test
  fun repointPlace_movesStopsAndReportsOnlyTheRemainingPlace() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(10), arrivalMin = 90), testStop(uuid(2), uuid(20), arrivalMin = 120), testStop(uuid(3), uuid(10), arrivalMin = 150)))

    assertEquals(listOf(StopId(uuid(1)), StopId(uuid(3))), track.repointPlace(PlaceId(uuid(10)), PlaceId(uuid(30))))

    assertEquals(listOf(PlaceId(uuid(30)), PlaceId(uuid(20)), PlaceId(uuid(30))), track.stops.map { it.placeId })
    // 消える場所は見直し・回収の対象にしない（もう消える）。
    assertEquals(listOf(StopsChanged(setOf(PlaceId(uuid(30))))), track.events())
  }

  @Test
  fun repointPlace_withoutStopsAtThePlace_isNoOp() {
    val track = testTrack(stops = listOf(testStop(uuid(1), uuid(20), arrivalMin = 90)))
    assertTrue(track.repointPlace(PlaceId(uuid(10)), PlaceId(uuid(30))).isEmpty())
    assertTrue(track.repointPlace(PlaceId(uuid(20)), PlaceId(uuid(20))).isEmpty())
    assertTrue(track.events().isEmpty())
  }

  // 写真（→ docs/specs/photos.md の「経路詳細での見え方」）

  @Test
  fun movePhotos_withOrder_insertsBeforeAnchor_andRenumbersTheSection() {
    val dated = Photo(uuid(501), uuid(1), null, at(30), "a")
    val first = Photo(uuid(502), uuid(1), null, null, "b", area = PhotoArea.BEFORE_START, position = 0)
    val unplaced = Photo(uuid(503), uuid(1), null, null, "c", position = 1)
    val track = testTrack(photos = listOf(dated, first, unplaced))

    track.movePhotos(listOf(uuid(503)), PhotoPlace(PhotoArea.BEFORE_START), beforePhotoId = uuid(501), order = listOf(uuid(503), uuid(502)))

    val byId = track.photos.associateBy { it.id }
    assertEquals(uuid(501), byId.getValue(uuid(503)).beforePhotoId)
    assertEquals(listOf(0, 1), listOf(uuid(503), uuid(502)).map { byId.getValue(it).position })
    assertNull(byId.getValue(uuid(501)).area)
  }

  @Test
  fun removePhoto_repointsAnchoredPhotosToTheNextDatedPhoto() {
    val first = Photo(uuid(501), uuid(1), null, at(10), "a")
    val next = Photo(uuid(502), uuid(1), null, at(20), "b")
    val anchored = Photo(uuid(503), uuid(1), null, null, "c", area = PhotoArea.BEFORE_START, beforePhotoId = uuid(501))
    val track = testTrack(photos = listOf(first, next, anchored))

    track.removePhoto(uuid(501))
    assertEquals(uuid(502), track.photos.single { it.id == uuid(503) }.beforePhotoId)

    track.removePhoto(uuid(502))
    assertNull(track.photos.single().beforePhotoId)
  }

  @Test
  fun mergeStops_movesPhotosOfAbsorbedStopsToSurvivor() {
    val photo = Photo(uuid(501), uuid(1), uuid(12), at(30), "a")
    val track = testTrack(stops = listOf(testStop(uuid(11), uuid(100), 0), testStop(uuid(12), uuid(100), 30)), photos = listOf(photo))

    track.mergeStops(listOf(StopId(uuid(11)), StopId(uuid(12))))

    assertEquals(listOf(uuid(11)), track.photos.map { it.stopId })
  }
}
