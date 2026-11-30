package com.pathly.presentation.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** 画面に出す数字の書き方（→ docs/designs/ui.md の「数字・日付の書き方」）。 */
class DisplayFormatsTest {

  @Test
  fun `距離は数字と km の間を空け小数1桁`() {
    assertEquals("1.8 km", formatKm(1_800.0))
    assertEquals("0.0 km", formatKm(0.0))
  }

  // 合計の距離は 100 km 以上で小数を落として 3 桁区切りにする（帯の数字を短く読みやすく）。
  @Test
  fun `合計の距離は100km以上を3桁区切りにする`() {
    assertEquals("4.3 km", formatTotalKm(4_250.0))
    assertEquals("99.9 km", formatTotalKm(99_940.0))
    assertEquals("3,815 km", formatTotalKm(3_815_040.0))
  }

  @Test
  fun `記録中の距離は小数2桁`() {
    assertEquals("1.83 km", formatRecordingKm(1_834.0))
    assertEquals("0.00 km", formatRecordingKm(null))
  }

  @Test
  fun `おおよその距離は10m単位`() {
    assertEquals("10 m 以内", formatApproxMeters(4.0))
    assertEquals("約 120 m", formatApproxMeters(117.0))
  }

  @Test
  fun `時間の長さは単位を詰めて0分を省く`() {
    assertEquals("0分", formatDuration(0))
    assertEquals("45分", formatDuration(45))
    assertEquals("3時間", formatDuration(180))
    assertEquals("2時間5分", formatDuration(125))
    assertEquals("41時間20分", formatDuration(41L * 60 + 20))
  }

  @Test
  fun `滞在は60分を超えたら時間で書く`() {
    assertEquals("滞在45分", formatStay(45))
    assertEquals("滞在2時間15分", formatStay(135))
  }
}
