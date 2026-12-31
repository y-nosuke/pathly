package com.pathly.presentation.history.photos

import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.StopView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GpsPoint
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date

/** 地図に出す写真の位置と、まとめ方。→ docs/specs/photos.md の「地図での見え方」 */
class PhotoMapPinsTest {

  // 記録は 0〜600 秒。立ち寄りは 100〜200 秒の 1 つ。
  private val stops = listOf(
    StopView(
      uuid(1),
      PlaceView(uuid(1), "カフェ", 35.5, 135.5, null, null, null, null, null, Date(0), Date(0)),
      uuid(100),
      Date(100_000),
      Date(200_000),
    ),
  )
  private val points = listOf(point(0, 35.0), point(300, 35.1), point(600, 35.2))

  private fun point(seconds: Long, latitude: Double) = GpsPoint(seconds, uuid(100), latitude, 135.0, null, 5f, null, null, timestamp = Date(seconds * 1000), createdAt = Date(0))

  private fun photo(id: Long, at: Long?, location: Coordinate? = null) = PhotoItem(uuid(id), null, at?.let(Instant::ofEpochSecond), null, location = location)

  private fun mapPoints(vararg photos: PhotoItem): List<PhotoMapPoint> {
    val start = Instant.ofEpochSecond(0)
    val end = Instant.ofEpochSecond(600)
    return photoMapPoints(arrangePhotos(stops, photos.toList(), start, end), stops, points, start, end)
  }

  @Test
  fun photoUnderStop_usesStopPosition_overItsOwnLocation() {
    val result = mapPoints(photo(1, 150, Coordinate(36.0, 136.0))).single()

    assertEquals(Coordinate(35.5, 135.5), result.position)
    assertTrue(result.atStop)
  }

  @Test
  fun movingPhoto_usesItsLocation() {
    val result = mapPoints(photo(1, 280, Coordinate(36.0, 136.0))).single()

    assertEquals(Coordinate(36.0, 136.0), result.position)
  }

  @Test
  fun movingPhotoWithoutLocation_usesRoutePointNearestInTime() {
    val result = mapPoints(photo(1, 280), photo(2, 500)).map { it.position.latitude }

    assertEquals(listOf(35.1, 35.2), result)
  }

  @Test
  fun photoWithoutAnyPosition_isNotShown() {
    // 記録の時間の外で位置情報が無いもの・撮影日時も位置情報も無いもの。
    assertEquals(emptyList<PhotoMapPoint>(), mapPoints(photo(1, -10), photo(2, 700), photo(3, null)))
  }

  @Test
  fun outsideRecordTime_withLocation_isShown() {
    assertEquals(1, mapPoints(photo(1, 700, Coordinate(36.0, 136.0))).size)
  }

  @Test
  fun nearPhotos_becomeOnePin_atTheStopWhenOneOfThemIsThere() {
    val moving = PhotoMapPoint(photo(1, 90), Coordinate(35.50001, 135.50001), atStop = false)
    val atStop = PhotoMapPoint(photo(2, 150), Coordinate(35.5, 135.5), atStop = true)
    val far = PhotoMapPoint(photo(3, 500), Coordinate(35.6, 135.6), atStop = false)

    val pins = photoMapPins(listOf(moving, atStop, far), zoom = 15f)

    assertEquals(listOf(listOf(uuid(1), uuid(2)), listOf(uuid(3))), pins.map { it.id })
    assertEquals(Coordinate(35.5, 135.5), pins.first().position)
    assertTrue(pins.first().atStop)
  }

  @Test
  fun zoomingIn_splitsPinsButKeepsSameSpotTogether() {
    val a = PhotoMapPoint(photo(1, 90), Coordinate(35.0, 135.0), atStop = false)
    val b = PhotoMapPoint(photo(2, 95), Coordinate(35.0, 135.0), atStop = false)
    val c = PhotoMapPoint(photo(3, 99), Coordinate(35.001, 135.0), atStop = false)

    assertEquals(1, photoMapPins(listOf(a, b, c), zoom = 12f).size)
    assertEquals(listOf(2, 1), photoMapPins(listOf(a, b, c), zoom = 21f).map { it.photos.size })
  }

  @Test
  fun `範囲を合わせる余白は、地図が広ければ写真の印の分まで広げる`() {
    assertEquals(250, photoFitPaddingPx(80, 250, width = 1080, height = 900))
  }

  @Test
  fun `地図が狭いときは短い辺の3分の1までにし、元の余白は下回らない`() {
    assertEquals(150, photoFitPaddingPx(80, 250, width = 1080, height = 450))
    assertEquals(80, photoFitPaddingPx(80, 250, width = 1080, height = 0))
  }
}
