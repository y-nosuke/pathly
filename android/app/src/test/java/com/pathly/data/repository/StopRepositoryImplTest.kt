package com.pathly.data.repository

import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.NamedPlaceRow
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.RecordingEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.DetectedStop
import com.pathly.domain.model.PlaceCategory
import com.pathly.domain.model.PlaceSearchResult
import com.pathly.domain.model.StopCandidate
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class StopRepositoryImplTest : PlaceStopRepositoryTestBase() {

  // 記録中の再解析は「境界（確定済みの過去）以前」だけを候補にする。滞在中・末尾はライブ検出に
  // 任せて重複を防ぎつつ、記録中に誤って消した過去の立ち寄りは候補に出せること。
  @Test
  fun detectMissingStops_whileRecording_capsAtBoundary_offersPastExcludesTail() = runTest {
    val points = twoClustersDwellingAtTail()
    coEvery { smoothedPointDao.getByTrackAfter(1L, any()) } answers {
      val afterMillis = secondArg<Long>()
      points.filter { it.timestamp.time > afterMillis }
    }
    coEvery { smoothedPointDao.getByTrack(1L) } returns points
    coEvery { stopDao.getByTrack(1L) } returns emptyList()
    coEvery { placeDao.getById(50L) } returns
      PlaceEntity(id = 50L, latitude = 35.01, longitude = 139.01)
    coEvery { stopDao.insert(any()) } returns 500L
    coEvery { placeResolutionDao.getByPlace(50L) } returns null
    coEvery { resolver.resolve(any(), any()) } returns PlacesNameResolver.Outcome.NotAttempted
    // 生の現在地はクラスタB（滞在中）の中心付近にある＝滞在中。
    coEvery { gpsPointDao.getLatestPoint(1L) } returns gp(35.0100, 139.0100)

    // 記録中の検出がクラスタA（0-240s）を確定し、到達点を A.departure(240s) まで進めた
    // （末尾のクラスタB は滞在中で未確定＝立ち寄り中）。
    coEvery { recordingDao.get(1L) } returns recordingAt(boundaryMillis = 240_000L)

    // ユーザーが記録中に A を削除した想定（getByTrack は空）。再解析すると…
    val candidates = stops.detectMissingStops(1L)

    // 境界(240s)以前の A だけが候補に出る。滞在中の末尾 B（departure 540s）は出ない。
    assertEquals(1, candidates.size)
    assertEquals(Date(0L), candidates[0].detected.arrivalTime)
    assertEquals(Date(240_000L), candidates[0].detected.departureTime)
  }

  @Test
  fun detectMissingStops_noExisting_returnsAllDetected() = runTest {
    coEvery { smoothedPointDao.getByTrack(1L) } returns finishedVisitPoints()
    coEvery { stopDao.getByTrack(1L) } returns emptyList()
    coEvery { resolver.resolve(any(), any()) } returns PlacesNameResolver.Outcome.NotAttempted

    val result = stops.detectMissingStops(1L)

    // 一覧が空なので検出した立ち寄りがそのまま候補になる。永続化はしない。
    assertEquals(1, result.size)
    coVerify(exactly = 0) { stopDao.insert(any()) }
  }

  // Places に問い合わせている間は、書き込みのロックを持っていない（→ adr/0067。持ったまま待つと記録中の書き込みまで止まる）。
  @Test
  fun detectMissingStops_looksUpNames_withoutHoldingTheWriteLock() = runTest {
    coEvery { smoothedPointDao.getByTrack(1L) } returns finishedVisitPoints()
    coEvery { stopDao.getByTrack(1L) } returns emptyList()
    var lockWasFree: Boolean? = null
    coEvery { resolver.resolve(any(), any()) } coAnswers {
      // ロックを持ったままなら取れずに時間切れになる（再入できないため）。
      lockWasFree = withTimeoutOrNull(1_000L) { session.withLock { true } } ?: false
      PlacesNameResolver.Outcome.Found("カフェ", "住所", null, "gp-1", 35.5, 139.5)
    }

    val result = stops.detectMissingStops(1L)

    assertEquals(true, lockWasFree)
    assertEquals("カフェ", result.single().name)
  }

  @Test
  fun detectMissingStops_addsDisplayName_fromPlaces() = runTest {
    coEvery { smoothedPointDao.getByTrack(1L) } returns finishedVisitPoints()
    coEvery { stopDao.getByTrack(1L) } returns emptyList()
    coEvery { resolver.resolve(any(), any()) } returns
      PlacesNameResolver.Outcome.Found("カフェ", "住所", PlaceCategory("cafe", "カフェ・喫茶"), "gp-1", 35.5, 139.5)

    val result = stops.detectMissingStops(1L)

    // 候補には追加前の判断用に表示名が付く（永続化はしない）。
    assertEquals("カフェ", result.single().name)
    assertEquals("gp-1", result.single().googlePlaceId)
    coVerify(exactly = 0) { stopDao.insert(any()) }
  }

  @Test
  fun detectMissingStops_reusesNearbyNamedPlace_withoutCallingPlaces() = runTest {
    coEvery { smoothedPointDao.getByTrack(1L) } returns finishedVisitPoints()
    coEvery { stopDao.getByTrack(1L) } returns emptyList()
    // 候補座標のすぐ近くに命名済みの place がある → それを再利用し Places は叩かない。
    coEvery { placeDao.getNamedPlacesInBounds(any(), any(), any(), any()) } returns listOf(
      NamedPlaceRow(
        id = 7L,
        name = "自宅",
        latitude = 35.0,
        longitude = 139.0,
        googlePlaceId = null,
        googleName = null,
        googleAddress = null,
        googleLatitude = null,
        googleLongitude = null,
        categoryCode = null,
        categoryDisplayName = null,
      ),
    )

    val result = stops.detectMissingStops(1L)

    assertEquals("自宅", result.single().name)
    coVerify(exactly = 0) { resolver.resolve(any(), any()) }
  }

  @Test
  fun detectMissingStops_overlappingExisting_isExcluded() = runTest {
    coEvery { smoothedPointDao.getByTrack(1L) } returns finishedVisitPoints()
    coEvery { stopDao.getByTrack(1L) } returns listOf(
      StopEntity(id = 1L, placeId = 10L, trackId = 1L, arrivalTime = Date(0), departureTime = Date(240_000)),
    )

    val result = stops.detectMissingStops(1L)

    // 既存の立ち寄りと時間帯が重なる候補は「一覧に有る」として除外される。
    assertTrue(result.isEmpty())
  }

  @Test
  fun detectMissingStops_nonOverlappingExisting_isKept() = runTest {
    coEvery { smoothedPointDao.getByTrack(1L) } returns finishedVisitPoints()
    coEvery { stopDao.getByTrack(1L) } returns listOf(
      StopEntity(id = 1L, placeId = 10L, trackId = 1L, arrivalTime = Date(10_000_000), departureTime = Date(10_100_000)),
    )
    coEvery { resolver.resolve(any(), any()) } returns PlacesNameResolver.Outcome.NotAttempted

    val result = stops.detectMissingStops(1L)

    // 時間帯が重ならない既存があっても、取りこぼした候補は残す。
    assertEquals(1, result.size)
  }

  private fun recordingAt(boundaryMillis: Long) = RecordingEntity(
    trackId = 1L,
    detectionBoundary = Date(boundaryMillis),
    detectedArrival = null,
    detectedDeparture = null,
    detectedLatitude = null,
    detectedLongitude = null,
    detectedPlaceId = null,
    detectedVisible = false,
    manualPlaceId = null,
    manualArrival = null,
    manualAnchorLatitude = null,
    manualAnchorLongitude = null,
    manualLastInside = null,
    manualCreatedPlace = false,
    manualOutsideSince = null,
    manualNote = null,
    manualDismissed = false,
  )
}
