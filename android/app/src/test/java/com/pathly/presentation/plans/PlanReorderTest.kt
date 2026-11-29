package com.pathly.presentation.plans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 計画の行の並べ替えの、端での送りの速さ（→ docs/specs/plans.md の「並べ替え」・#288）。 */
class PlanReorderTest {

  // 一覧の表示範囲は 0〜1000px、帯は 100px、最大は 300px/秒。
  private fun velocity(center: Float, grabCenter: Float) = autoScrollVelocity(
    center = center,
    grabCenter = grabCenter,
    viewportStart = 0f,
    viewportEnd = 1000f,
    edge = 100f,
    maxSpeed = 300f,
  )

  @Test
  fun outsideTheEdges_doesNotScroll() {
    assertEquals(0f, velocity(center = 500f, grabCenter = 500f))
    assertEquals(0f, velocity(center = 899f, grabCenter = 500f))
    assertEquals(0f, velocity(center = 101f, grabCenter = 500f))
  }

  @Test
  fun speedGrowsTowardTheEdge_andStopsAtTheMax() {
    // 寄せた割合の 2 乗（帯の 1/4 で 1/16、半分で 1/4）。
    assertEquals(18.75f, velocity(center = 925f, grabCenter = 500f))
    assertEquals(75f, velocity(center = 950f, grabCenter = 500f))
    assertEquals(300f, velocity(center = 1000f, grabCenter = 500f))
    assertEquals(300f, velocity(center = 1100f, grabCenter = 500f))
    assertEquals(-75f, velocity(center = 50f, grabCenter = 500f))
    assertEquals(-300f, velocity(center = -20f, grabCenter = 500f))
  }

  @Test
  fun grabbedInsideTheEdge_countsFromWhereItWasGrabbed() {
    // 下の帯の中（中心 940）で掴んだ: 動かさなければ送らず、上へ動かしても下へは送らない。
    assertEquals(0f, velocity(center = 940f, grabCenter = 940f))
    assertEquals(0f, velocity(center = 920f, grabCenter = 940f))
    // 少し（10px）下へ動かすと、掴んだ所から端まで（60px）の 1/6 の 2 乗の速さでゆっくり送る。
    val nudged = velocity(center = 950f, grabCenter = 940f)
    assertEquals(300f / 36f, nudged, 0.01f)
    assertTrue(nudged < velocity(center = 990f, grabCenter = 940f))
    // 上の帯の中でも同じ。
    assertEquals(0f, velocity(center = 60f, grabCenter = 60f))
    assertEquals(-300f / 36f, velocity(center = 50f, grabCenter = 60f), 0.01f)
    // 端のすぐ近く（5px）で掴んでも、帯の半分（50px）かけて速くする。
    assertEquals(3f, velocity(center = 1000f, grabCenter = 995f), 0.01f)
  }
}
