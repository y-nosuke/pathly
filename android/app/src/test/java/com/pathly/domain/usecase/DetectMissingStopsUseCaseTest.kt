package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.query.NamedPlace
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.recording.FakeRecordedPoints
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.recording.Recording
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.Stop
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date

/**
 * [DetectMissingStopsUseCase]: 経路詳細の再解析の候補（→ docs/specs/stops.md）。候補を出すだけで何も書かない。
 */
class DetectMissingStopsUseCaseTest {

  private val tracks = FakeTrackRepository()
  private val recordings = FakeRecordingRepository()
  private val points = FakeRecordedPoints()
  private val placeQueries = mockk<PlaceQueries>(relaxed = true)
  private val nameLookup = mockk<PlaceNameLookup>()
  private val unitOfWork = testUnitOfWork()
  private val useCase = DetectMissingStopsUseCase(unitOfWork, tracks, recordings, points, placeQueries, nameLookup)

  init {
    coEvery { nameLookup.lookup(any()) } returns PlaceNameLookup.Result.NotAttempted
  }

  private fun sp(lat: Double, lon: Double, timeSec: Long) = GpsPoint(
    id = 0L,
    trackId = uuid(1),
    latitude = lat,
    longitude = lon,
    altitude = null,
    accuracy = 0f,
    speed = null,
    bearing = null,
    timestamp = Date(timeSec * 1000L),
    createdAt = Date(timeSec * 1000L),
  )

  // 50m 圏内に 4 分滞在 → 遠くへ移動（離脱）。確定した立ち寄り 1 件。
  private fun finishedVisitPoints() = listOf(
    sp(35.0000, 139.0000, 0),
    sp(35.0001, 139.0000, 60),
    sp(35.0000, 139.0001, 120),
    sp(35.0001, 139.0001, 180),
    sp(35.0000, 139.0000, 240),
    sp(35.0100, 139.0100, 300), // 約 1.4km 離れる＝離脱
  )

  // クラスタ A [0-240s]（過去・確定できる）→ 約 1.4km 移動 → クラスタ B [300-540s]（末尾まで滞在中）。
  private fun twoClustersDwellingAtTail() = finishedVisitPoints() + listOf(
    sp(35.0101, 139.0100, 360),
    sp(35.0100, 139.0101, 420),
    sp(35.0101, 139.0101, 480),
    sp(35.0100, 139.0100, 540),
  )

  private fun givenTrack(smoothed: List<GpsPoint>, stops: List<Stop> = emptyList(), recording: Boolean = false) {
    tracks.put(testTrack(id = uuid(1), stops = stops, recording = recording))
    points.smoothedPoints[TrackId(uuid(1))] = smoothed.toMutableList()
  }

  private fun stopBetween(arrivalSec: Long, departureSec: Long) = testStop(id = uuid(1), placeId = uuid(10), arrivalMin = 0).copy(
    period = StayPeriod(Instant.ofEpochSecond(arrivalSec), Instant.ofEpochSecond(departureSec)),
  )

  // 記録中の再解析は「到達点（確定済みの過去）以前」だけを候補にする。滞在中・末尾は記録中の検出に任せて重複を防ぎつつ、
  // 記録中に誤って消した過去の立ち寄りは候補に出せること。
  @Test
  fun whileRecording_capsAtBoundary_offersPastExcludesTail() = runTest {
    givenTrack(twoClustersDwellingAtTail(), recording = true)
    // 記録中の検出がクラスタ A（0-240s）を確定し、到達点を A の出発（240s）まで進めた（B は滞在中）。
    recordings.put(Recording(TrackId(uuid(1)), detectionBoundary = Instant.ofEpochSecond(240), detectedStay = null, manualStay = null))

    val candidates = useCase(uuid(1))

    assertEquals(1, candidates.size)
    assertEquals(Date(0L), candidates[0].detected.arrivalTime)
    assertEquals(Date(240_000L), candidates[0].detected.departureTime)
  }

  @Test
  fun whileRecording_withoutBoundary_offersNothing() = runTest {
    givenTrack(twoClustersDwellingAtTail(), recording = true)
    recordings.put(Recording.start(TrackId(uuid(1))))

    assertTrue(useCase(uuid(1)).isEmpty())
  }

  @Test
  fun noExisting_returnsAllDetected_withoutWriting() = runTest {
    givenTrack(finishedVisitPoints())

    val result = useCase(uuid(1))

    // 一覧が空なので検出した立ち寄りがそのまま候補になる。何も書かない。
    assertEquals(1, result.size)
    assertEquals(0, tracks.saveCount)
  }

  @Test
  fun unknownTrack_returnsEmpty() = runTest {
    assertTrue(useCase(uuid(9)).isEmpty())
  }

  // Places に問い合わせている間は、書き込みのロックを持っていない（→ adr/0067。持ったまま待つと記録中の書き込みまで止まる）。
  @Test
  fun looksUpNames_withoutHoldingTheWriteLock() = runTest {
    givenTrack(finishedVisitPoints())
    var lockWasFree: Boolean? = null
    coEvery { nameLookup.lookup(any()) } coAnswers {
      // ロックを持ったままなら取れずに時間切れになる（再入できないため）。
      lockWasFree = withTimeoutOrNull(1_000L) { unitOfWork.run { true } } ?: false
      PlaceNameLookup.Result.Found(FacilityLink("gp-1", "カフェ"))
    }

    val result = useCase(uuid(1))

    assertEquals(true, lockWasFree)
    assertEquals("カフェ", result.single().name)
  }

  @Test
  fun addsDisplayName_fromPlaces() = runTest {
    givenTrack(finishedVisitPoints())
    coEvery { nameLookup.lookup(any()) } returns PlaceNameLookup.Result.Found(
      FacilityLink("gp-1", "カフェ", "住所", PlaceCategory("cafe", "カフェ・喫茶"), Coordinate(35.5, 139.5)),
    )

    val result = useCase(uuid(1)).single()

    // 候補には追加前の判断用に表示名が付く。施設の代表点も引き継ぐ。
    assertEquals("カフェ", result.name)
    assertEquals("gp-1", result.googlePlaceId)
    assertEquals(35.5, result.googleLatitude!!, 0.0)
  }

  @Test
  fun reusesNearbyNamedPlace_withoutCallingPlaces() = runTest {
    givenTrack(finishedVisitPoints())
    // 候補の座標のすぐ近くに名前のある場所がある → それを借り、Places は叩かない。
    coEvery { placeQueries.loadNamedPlacesNear(any(), any()) } returns listOf(
      NamedPlace(uuid(7), 35.0, 139.0, "自宅", null, null, null, null, null, null),
    )

    val result = useCase(uuid(1))

    assertEquals("自宅", result.single().name)
    assertEquals("足すときは、名前を借りた場所に入れる", uuid(7), result.single().namedAfter)
    coVerify(exactly = 0) { nameLookup.lookup(any()) }
  }

  @Test
  fun severalNamedPlacesNearby_borrowsTheNearestName() = runTest {
    givenTrack(finishedVisitPoints())
    coEvery { placeQueries.loadNamedPlacesNear(any(), any()) } returns listOf(
      NamedPlace(uuid(7), 35.0002, 139.0, "少し遠い", null, null, null, null, null, null),
      NamedPlace(uuid(8), 35.0, 139.0, "近い", null, null, null, null, null, null),
    )

    assertEquals("近い", useCase(uuid(1)).single().name)
  }

  @Test
  fun overlappingExisting_isExcluded() = runTest {
    givenTrack(finishedVisitPoints(), stops = listOf(stopBetween(0, 240)))

    // 既存の立ち寄りと時間帯が重なる候補は「一覧に有る」として除外される。
    assertTrue(useCase(uuid(1)).isEmpty())
  }

  @Test
  fun nonOverlappingExisting_isKept() = runTest {
    givenTrack(finishedVisitPoints(), stops = listOf(stopBetween(10_000, 10_100)))

    // 時間帯が重ならない既存があっても、取りこぼした候補は残す。
    assertEquals(1, useCase(uuid(1)).size)
  }
}
