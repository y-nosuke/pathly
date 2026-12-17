package com.pathly.domain.place

import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 場所の集約の、まとめる・消す・回収の決まり（→ adr/0037・docs/specs/places.md の「手で場所をまとめる」「消す」）。
 * 立ち寄りの事実・計画に入っているかは引数で渡す。
 */
class PlaceMergeDeleteTest {

  private val wishedAt = Instant.parse("2026-06-01T00:00:00Z")
  private val now = Instant.parse("2026-12-10T00:00:00Z")
  private val stopAt = Instant.parse("2026-07-01T10:00:00Z")
  private val facility = FacilityLink("gp-1", "神社")
  private fun stops(vararg ids: Uuid) = PlaceStops(ids.map { StopFact(StopId(it), stopAt) })
  private fun round(id: Uuid, stopId: Uuid) = WishFulfillment(id, Priority.LOW, wishedAt, stopAt, WishFulfillmentSource.STOP, StopId(stopId))

  // ---- まとめる ----

  @Test
  fun `まとめる_名前は残る方、メモはつなげ、消える方からPlaceMergedが出る`() {
    val into = testPlace(uuid(1), name = "本店", note = "駐車場あり")
    val from = testPlace(uuid(2), name = "カフェ", note = "テラス席")

    assertTrue(into.absorb(from, now))

    assertEquals("本店", into.name?.value)
    assertEquals("駐車場あり\nテラス席", into.note?.value)
    assertEquals(now, into.updatedAt)
    assertEquals(listOf(PlaceMerged(PlaceId(uuid(2)), into = PlaceId(uuid(1)))), from.pullEvents())
    assertTrue("残る方はイベントを出さない（立ち寄りの付け替えから見直しが続く）", into.pullEvents().isEmpty())
  }

  @Test
  fun `まとめる_残る方に名前が無ければ消える方の名前を使う`() {
    val into = testPlace(uuid(1))
    into.absorb(testPlace(uuid(2), name = "カフェ"), now)
    assertEquals("カフェ", into.name?.value)
  }

  @Test
  fun `まとめる_行きたいは無い方が受け取り、両方なら高い優先度`() {
    val into = testPlace(uuid(1))
    into.absorb(testPlace(uuid(2), wish = Wish(uuid(9), Priority.MEDIUM, wishedAt, wishedAt)), now)
    assertEquals(Priority.MEDIUM, into.wish?.priority)
    assertNotEquals("相手の行は相手と一緒に消えるので、新しい行にする", uuid(9), into.wish?.rowId)

    val both = testPlace(uuid(3), wish = Wish(uuid(5), Priority.LOW, wishedAt, wishedAt))
    both.absorb(testPlace(uuid(4), wish = Wish(uuid(6), Priority.HIGH, wishedAt, wishedAt)), now)
    assertEquals(Priority.HIGH, both.wish?.priority)
    assertEquals("行は残る方のもの", uuid(5), both.wish?.rowId)
  }

  @Test
  fun `まとめる_履歴と訪問済みの印を引き継ぐ`() {
    val into = testPlace(uuid(1), fulfillments = listOf(round(uuid(10), uuid(100))))
    into.absorb(testPlace(uuid(2), visitedMarkedAt = wishedAt, fulfillments = listOf(round(uuid(11), uuid(101)))), now)

    assertEquals(listOf(StopId(uuid(100)), StopId(uuid(101))), into.fulfillments.map { it.stopId })
    assertEquals("残る方の行はそのまま", uuid(10), into.fulfillments[0].rowId)
    assertNotEquals("相手の行は相手と一緒に消えるので、新しい行にする", uuid(11), into.fulfillments[1].rowId)
    assertEquals(wishedAt, into.visitedMarkedAt)
  }

  @Test
  fun `まとめる_施設は残る方に無ければ移し、消える方からは外す`() {
    val into = testPlace(uuid(1))
    val from = testPlace(uuid(2), facility = facility, resolution = FacilityResolution(wishedAt))

    into.absorb(from, now)

    assertEquals(facility, into.facility)
    assertEquals(wishedAt, into.resolution?.resolvedAt)
    assertNull("施設は 1 つの場所にしか付かない", from.facility)
  }

  @Test
  fun `まとめる_残る方の施設が優先`() {
    val own = FacilityLink("gp-own", "本店")
    val into = testPlace(uuid(1), facility = own)
    val from = testPlace(uuid(2), facility = facility)

    into.absorb(from, now)

    assertEquals(own, into.facility)
    assertNull(from.facility)
  }

  @Test
  fun `まとめる_どちらかが自分で作った場所なら残る方も自分で作った場所にする`() {
    val into = testPlace(uuid(1), source = PlaceSource.DETECTED)
    into.absorb(testPlace(uuid(2), source = PlaceSource.USER), now)
    assertEquals(PlaceSource.USER, into.source)

    val detected = testPlace(uuid(3), source = PlaceSource.DETECTED)
    detected.absorb(testPlace(uuid(4), source = PlaceSource.DETECTED), now)
    assertEquals(PlaceSource.DETECTED, detected.source)
  }

  @Test
  fun `まとめる_同じ場所は何もしない`() {
    val place = testPlace(uuid(1), name = "本店")
    assertFalse(place.absorb(testPlace(uuid(1)), now))
    assertTrue(place.pullEvents().isEmpty())
  }

  @Test
  fun `聞かずにまとめてよいのは中身が無く計画にも入っていない場所だけ`() {
    assertTrue(testPlace(uuid(1)).isMergeableWithoutAsking(inPlan = false))
    assertTrue("由来は見ない", testPlace(uuid(1), source = PlaceSource.DETECTED).isMergeableWithoutAsking(inPlan = false))
    assertFalse(testPlace(uuid(1)).isMergeableWithoutAsking(inPlan = true))
    assertFalse(testPlace(uuid(1), name = "神社").isMergeableWithoutAsking(inPlan = false))
    assertFalse(testPlace(uuid(1), note = "メモ").isMergeableWithoutAsking(inPlan = false))
    assertFalse(testPlace(uuid(1), wish = Wish(uuid(5), Priority.LOW, wishedAt, wishedAt)).isMergeableWithoutAsking(inPlan = false))
    assertFalse(testPlace(uuid(1), visitedMarkedAt = wishedAt).isMergeableWithoutAsking(inPlan = false))
    assertFalse(testPlace(uuid(1), fulfillments = listOf(round(uuid(10), uuid(100)))).isMergeableWithoutAsking(inPlan = false))
  }

  // ---- 消す ----

  @Test
  fun `消す_立ち寄りが無ければPlaceDeletedを出す`() {
    val place = testPlace(uuid(1), wish = Wish(uuid(5), Priority.LOW, wishedAt, wishedAt))
    assertTrue(place.delete(PlaceStops.NONE))
    assertEquals(listOf(PlaceDeleted(PlaceId(uuid(1)))), place.pullEvents())
  }

  @Test
  fun `消す_立ち寄りのある場所は消せない`() {
    val place = testPlace(uuid(1))
    assertFalse(place.delete(stops(uuid(100))))
    assertTrue(place.pullEvents().isEmpty())
  }

  // ---- 回収 ----

  @Test
  fun `回収_どこからも使われない検出由来の場所だけ`() {
    val unused = testPlace(uuid(1), source = PlaceSource.DETECTED)
    assertTrue(unused.recycleIfUnused(PlaceStops.NONE, inPlan = false))
    assertEquals(listOf(PlaceDeleted(PlaceId(uuid(1)))), unused.pullEvents())

    assertFalse("自分で作った場所は残す", testPlace(uuid(2), source = PlaceSource.USER).recycleIfUnused(PlaceStops.NONE, inPlan = false))
    assertFalse("立ち寄りがある", testPlace(uuid(3), source = PlaceSource.DETECTED).recycleIfUnused(stops(uuid(100)), inPlan = false))
    assertFalse("計画に入っている", testPlace(uuid(4), source = PlaceSource.DETECTED).recycleIfUnused(PlaceStops.NONE, inPlan = true))
    assertFalse(
      "行きたい",
      testPlace(uuid(5), source = PlaceSource.DETECTED, wish = Wish(uuid(5), Priority.LOW, wishedAt, wishedAt)).recycleIfUnused(PlaceStops.NONE, inPlan = false),
    )
    assertFalse(
      "行きたいの履歴",
      testPlace(uuid(6), source = PlaceSource.DETECTED, fulfillments = listOf(round(uuid(10), uuid(100)))).recycleIfUnused(PlaceStops.NONE, inPlan = false),
    )
  }
}
