package com.pathly.domain.policy

import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.FakePlaceStopsQueries
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.Priority
import com.pathly.domain.place.StopFact
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.place.testPlace
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.StopsChanged
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * 行きたいの見直しのポリシー（→ docs/designs/domain-model.md の「ポリシー」・docs/specs/places.md の「行きたい」）。
 * 判断は場所の集約が持つので、ここでは「変わった場所の事実を集めて渡し、変わった場所だけ保存する」ことを見る。
 */
class ReconcileWishesPolicyTest {

  private val places = FakePlaceRepository()
  private val stops = FakePlaceStopsQueries()
  private val now = Instant.parse("2026-12-10T00:00:00Z")
  private val policy = ReconcileWishesPolicy(places, stops, Clock.fixed(now, ZoneOffset.UTC))
  private val unitOfWork = testUnitOfWork(policy)

  private val wishedAt = Instant.parse("2026-06-01T00:00:00Z")
  private val afterWish = Instant.parse("2026-07-01T00:00:00Z")

  @Test
  fun `立ち寄りが変わったイベントを受け持つ`() {
    assertTrue(policy.handles(StopsChanged(setOf(PlaceId(uuid(1))))))
  }

  @Test
  fun `変わった場所の立ち寄りの事実で行きたいを終え_変わった場所だけ保存する`() = runTest {
    places.put(testPlace(uuid(1), wish = Wish(uuid(5), Priority.HIGH, wishedAt, wishedAt)))
    places.put(testPlace(uuid(2), wish = Wish(uuid(6), Priority.LOW, wishedAt, wishedAt)))
    stops.stops[PlaceId(uuid(1))] = PlaceStops(listOf(StopFact(StopId(uuid(10)), afterWish)))

    val changed = unitOfWork.run { policy.reconcile(listOf(PlaceId(uuid(1)), PlaceId(uuid(2))), this) }

    assertEquals(1, changed)
    assertNull(places[uuid(1)]?.wish)
    assertEquals(StopId(uuid(10)), places[uuid(1)]?.fulfillments?.single()?.stopId)
    // 立ち寄りの無い場所 2 は変わらないので保存しない。
    assertEquals(uuid(6), places[uuid(2)]?.wish?.rowId)
    assertEquals(1, places.saveCount)
  }

  @Test
  fun `イベントで受けても同じく見直す`() = runTest {
    places.put(
      testPlace(uuid(1), fulfillments = listOf(WishFulfillment(uuid(3), Priority.LOW, wishedAt, afterWish, WishFulfillmentSource.STOP, StopId(uuid(10))))),
    )

    unitOfWork.run { policy.on(StopsChanged(setOf(PlaceId(uuid(1)))), this) }

    // 終わらせた立ち寄りが無くなったので行きたいに戻る（→ adr/0065）。
    assertEquals(wishedAt, places[uuid(1)]?.wish?.wishedAt)
    assertTrue(places[uuid(1)]!!.fulfillments.isEmpty())
  }

  @Test
  fun `場所が無い・空なら何もしない`() = runTest {
    assertEquals(0, unitOfWork.run { policy.reconcile(listOf(PlaceId(uuid(9))), this) })
    assertEquals(0, unitOfWork.run { policy.reconcile(emptyList(), this) })
    assertEquals(0, places.saveCount)
  }
}
