package com.pathly.domain.shared

import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.math.cos

/** 経路の補正（→ docs/designs/smoothing.md の「アルゴリズム」）。 */
class TrackSmootherTest {

  private fun point(
    index: Int,
    lat: Double,
    lon: Double,
    accuracy: Float = 5f,
    timeSec: Long = index * 10L,
  ): GpsPoint = GpsPoint(
    id = index.toLong(),
    trackId = uuid(1),
    latitude = lat,
    longitude = lon,
    altitude = null,
    accuracy = accuracy,
    speed = null,
    bearing = null,
    timestamp = Date(timeSec * 1000L),
    createdAt = Date(0L),
  )

  @Test
  fun smooth_withFewerThanThreePoints_returnsInput() {
    val points = listOf(point(0, 35.0, 139.0), point(1, 35.001, 139.0))
    assertEquals(points, TrackSmoother.smooth(points))
  }

  /** [i] 番目を北へ [north] m、東へ [east] m の点にする（原点は北緯 35 度・東経 139 度）。 */
  private fun at(i: Int, north: Double, east: Double = 0.0, accuracy: Float = 10f, timeSec: Long = i * 10L) = point(i, 35.0 + north / 110_540.0, 139.0 + east / (111_320.0 * cos(Math.toRadians(35.0))), accuracy, timeSec)

  private fun offsetMeters(a: GpsPoint, b: GpsPoint) = Geo.distanceMeters(a, b)

  @Test
  fun smooth_whenOnePointJumpsAway_leavesNoJumpInTheLine() {
    // 秒速 1.4m で北へ歩く途中、1 点だけ 2km 東に飛ぶ。
    val points = (0..20).map { i -> if (i == 10) at(i, i * 14.0, east = 2000.0, accuracy = 300f) else at(i, i * 14.0) }

    val result = TrackSmoother.smooth(points)

    result.forEach { p -> assertTrue("東へのずれ", offsetMeters(at(0, 0.0), p) < 300.0) }
    assertEquals(280.0, TrackSmoother.totalDistanceMeters(result), 20.0)
  }

  @Test
  fun smooth_whenSeveralAccurateLookingPointsJumpAway_leavesNoJumpInTheLine() {
    // 飛んだ点が精度の良いふりをして 3 点続いても、戻ってくれば除く。
    val points = (0..20).map { i -> if (i in 10..12) at(i, i * 14.0, east = 800.0) else at(i, i * 14.0) }

    val result = TrackSmoother.smooth(points)

    assertEquals(18, result.size)
    assertEquals(280.0, TrackSmoother.totalDistanceMeters(result), 20.0)
  }

  @Test
  fun smoothLive_whenOnePointJumpsAway_doesNotFollowIt() {
    // 記録中は点を除かず、外れ値の観測を使わない。
    val points = (0..20).map { i -> if (i == 10) at(i, i * 14.0, east = 2000.0) else at(i, i * 14.0) }

    val result = TrackSmoother.smoothLive(points)

    assertEquals(points.size, result.size)
    result.forEachIndexed { i, p -> assertTrue("$i 番目", offsetMeters(at(i, i * 14.0), p) < 20.0) }
  }

  @Test
  fun smooth_whenAccurateFixArrivesAfterStaleRepeats_doesNotOvershoot() {
    // 屋内で同じ古い位置（精度 100m）が続いた後、2km 先で精度の良い点が届いて歩き出す。良い点の近くに線が来る。
    val stale = (0..9).map { i -> at(i, 0.0, accuracy = 100f) }
    val walking = (10..20).map { i -> at(i, north = 2000.0 + (i - 10) * 14.0) }
    val points = stale + walking

    listOf(TrackSmoother.smooth(points), TrackSmoother.smoothLive(points)).forEach { result ->
      walking.forEach { p ->
        val smoothed = result.single { it.timestamp == p.timestamp }
        assertTrue("${p.id} 番目のずれ ${offsetMeters(p, smoothed)}m", offsetMeters(p, smoothed) < 30.0)
      }
      assertTrue("距離", TrackSmoother.totalDistanceMeters(result) < 2300.0)
    }
  }

  @Test
  fun smooth_whenOnlyCoarseFixesArrive_leavesGapInsteadOfInventedLine() {
    // 長い移動で衛星を見失い、同じ位置が精度 50km で 10 分届き続けた。そこは測れていないので、線を作らず途切れにする。
    val before = (0..9).map { i -> at(i, i * 50.0) }
    val lost = (10..69).map { i -> at(i, 450.0, accuracy = 50_000f) }
    val after = (70..79).map { i -> at(i, 20_000.0 + (i - 70) * 50.0) }

    val segments = TrackSmoother.smoothSegments(before + lost + after)

    assertEquals(listOf(10, 10), segments.map { it.size })
    assertEquals("途切れは直線で補う", offsetMeters(before.first(), after.last()), TrackSmoother.totalDistanceMeters(segments.flatten()), 10.0)
    assertTrue("測れた点が無ければ空", TrackSmoother.smooth(lost).isEmpty())
  }

  @Test
  fun smooth_whenFarFixArrivesAfterPause_doesNotShootPastIt() {
    // 1 分空いて 11.9km 先の点が届く（古い位置が残っていたときに起きる）。秒速 200m の速度が付くと、次の点が 1km 以上ずれる。
    val stale = (0..5).map { i -> at(i, 0.0, accuracy = 100f) }
    val moving = (0..5).map { i -> at(12 + i, 11_900.0 + i * 330.0) }

    val result = TrackSmoother.smooth(stale + moving)

    moving.forEach { p ->
      val offset = offsetMeters(p, result.single { it.timestamp == p.timestamp })
      assertTrue("${p.id} 番目のずれ ${offset}m", offset < 100.0)
    }
  }

  @Test
  fun smooth_atRightAngleTurn_doesNotCutTheCornerMuch() {
    // 秒速 10m で北へ 10 点、そこから東へ 10 点（10 秒間隔）。
    val points = (0..20).map { i -> at(i, north = minOf(i, 10) * 100.0, east = maxOf(i - 10, 0) * 100.0) }

    val corner = TrackSmoother.smooth(points)[10]

    assertTrue("角のずれ ${offsetMeters(points[10], corner)}m", offsetMeters(points[10], corner) < 30.0)
  }

  @Test
  fun smooth_atShinkansenSpeedFromTheStartOfASegment_keepsTheWholeSection() {
    // 途切れの後、いきなり秒速 83m で走っている区間。
    val points = (0..12).map { i -> at(i, north = i * 830.0) }

    listOf(TrackSmoother.smooth(points), TrackSmoother.smoothLive(points)).forEach { result ->
      result.forEachIndexed { i, p -> assertTrue("$i 番目のずれ ${offsetMeters(points[i], p)}m", offsetMeters(points[i], p) < 50.0) }
    }
  }

  @Test
  fun smoothLive_pointsBeforeTheLookaheadDoNotChangeWhenPointsAreAdded() {
    val points = (0..20).map { i -> at(i, north = i * 14.0, east = if (i % 2 == 0) 8.0 else -8.0) }

    val before = TrackSmoother.smoothLive(points.take(15))
    val after = TrackSmoother.smoothLive(points)

    val confirmed = 15 - TrackSmoother.LIVE_LOOKAHEAD
    assertEquals(before.take(confirmed), after.take(confirmed))
  }

  @Test
  fun smooth_doesNotMixPointsAcrossAGap() {
    // 10 分空けて 10km 先で再開する。欠落の前後はどちらも元の場所のまま。
    val points = (0..4).map { at(it, north = it * 14.0) } + (5..9).map { at(it, north = 10_000.0 + it * 14.0, timeSec = 600L + it * 10) }

    val result = TrackSmoother.smooth(points)

    result.forEachIndexed { i, p -> assertTrue("$i 番目", offsetMeters(points[i], p) < 20.0) }
  }

  @Test
  fun turningDegrees_straightLineIsZero() {
    val straight = (0..4).map { i -> point(i, 35.0 + i * 0.001, 139.0) }
    assertEquals(0.0, TrackSmoother.totalTurningDegrees(straight), 1.0)
  }
}
