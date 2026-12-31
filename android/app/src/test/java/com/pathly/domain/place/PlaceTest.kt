package com.pathly.domain.place

import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.VisitDate
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.uuid.Uuid

/**
 * 場所の集約の行きたいの決まり（→ docs/specs/places.md の「行きたい」・adr/0036・adr/0064・adr/0065・adr/0020）。
 * 仕様の場面をそのままテストにする。立ち寄りの事実は引数で渡す。
 */
class PlaceTest {

  private val t0 = Instant.parse("2026-01-01T00:00:00Z")
  private val wishedAt = Instant.parse("2026-06-01T00:00:00Z")
  private val now = Instant.parse("2026-12-10T00:00:00Z")
  private fun at(day: Int) = Instant.parse("2026-07-%02dT10:00:00Z".format(day))
  private fun stops(vararg stops: Pair<Uuid, Instant>) = PlaceStops(stops.map { (id, arrival) -> StopFact(StopId(id), arrival) })

  private fun wished(priority: Priority = Priority.HIGH, fulfillments: List<WishFulfillment> = emptyList()) = testPlace(wish = Wish(uuid(5), priority, wishedAt, wishedAt), fulfillments = fulfillments)

  private fun stopRound(id: Uuid, stopId: Uuid?, wishedAt: Instant, fulfilledAt: Instant, priority: Priority = Priority.LOW) = WishFulfillment(id, priority, wishedAt, fulfilledAt, WishFulfillmentSource.STOP, stopId?.let(::StopId))

  private fun Place.events() = pullEvents()

  // ---- 立ち寄りを直すのと同じ保存の旗 ----

  @Test
  fun `立ち寄りを消す保存で旗を外す_行きたいに戻らない`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(6), uuid(10), wishedAt, at(2))))

    place.setWishWithStopChange(false, PlaceStops.NONE, now)

    assertNull(place.wish)
    assertTrue(place.fulfillments.isEmpty())
  }

  @Test
  fun `立ち寄りを消す保存で旗を付ける_戻った回の行きたいのまま`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(6), uuid(10), wishedAt, at(2))))

    place.setWishWithStopChange(true, PlaceStops.NONE, now)

    assertEquals(Priority.LOW, place.wish?.priority)
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `もう行きたい場所に旗を付ける_優先度も入れた日時も変えない`() {
    val place = wished()

    place.setWishWithStopChange(true, PlaceStops.NONE, now)

    assertEquals(wished().wish, place.wish)
  }

  // ---- 行ったら行きたいは終わる ----

  @Test
  fun `入れた後の立ち寄りがある_行ったとして終わり履歴に1回`() {
    val place = wished()

    assertTrue(place.reconcileWithStops(stops(uuid(11) to at(3), uuid(10) to at(2)), now))

    assertNull(place.wish)
    // 入れた後の立ち寄りのうち、最初の到着で終わる。行った日時はその到着。
    val round = place.fulfillments.single()
    assertEquals(WishFulfillmentSource.STOP, round.source)
    assertEquals(StopId(uuid(10)), round.stopId)
    assertEquals(at(2), round.fulfilledAt)
    assertEquals(wishedAt, round.wishedAt)
    assertEquals(Priority.HIGH, round.priority)
    assertEquals(listOf(WishFulfilled(place.id)), place.events())
  }

  @Test
  fun `入れる前の立ち寄りでは終わらない`() {
    val place = wished()

    assertFalse(place.reconcileWithStops(stops(uuid(10) to t0), now))

    assertEquals(uuid(5), place.wish?.rowId)
    assertTrue(place.fulfillments.isEmpty())
  }

  @Test
  fun `入れた日時ちょうどの立ち寄りでは終わる`() {
    val place = wished()

    assertTrue(place.reconcileWithStops(stops(uuid(10) to wishedAt), now))

    assertNull(place.wish)
  }

  @Test
  fun `手動の訪問済みの印では終わらない`() {
    val place = wished()
    place.markVisited(true, PlaceStops.NONE, now)

    assertFalse(place.reconcileWithStops(PlaceStops.NONE, now))

    assertEquals(uuid(5), place.wish?.rowId)
  }

  @Test
  fun `自分で旗を外したときは履歴に残さない`() {
    val place = wished()

    place.removeWish()

    assertNull(place.wish)
    assertTrue(place.fulfillments.isEmpty())
  }

  @Test
  fun `いま行きたいは1件まで_入れても前の回のまま`() {
    val place = wished(priority = Priority.HIGH)

    place.addWish(Priority.LOW, now)

    assertEquals(Wish(uuid(5), Priority.HIGH, wishedAt, wishedAt), place.wish)
  }

  // ---- 終わらせた立ち寄りが無くなったら戻る（adr/0065） ----

  @Test
  fun `終わらせた立ち寄りを消す_履歴のその回が消え行きたいに戻る`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(2), priority = Priority.LOW)))

    assertTrue(place.reconcileWithStops(PlaceStops.NONE, now))

    assertTrue(place.fulfillments.isEmpty())
    // 入れた日時・優先度はその回のもの。
    assertEquals(Wish(place.wish!!.rowId, Priority.LOW, wishedAt, now), place.wish)
    assertEquals(listOf(WishRestored(place.id)), place.events())
  }

  @Test
  fun `経路ごと消して立ち寄りが指されなくなった回も戻る`() {
    // 立ち寄りを消すと、指す立ち寄りが無くなる（DB では SET NULL）。
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = null, wishedAt = wishedAt, fulfilledAt = at(2))))

    assertTrue(place.reconcileWithStops(PlaceStops.NONE, now))

    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `その立ち寄りをほかの場所へ付け替える_行きたいに戻る`() {
    // 付け替えた立ち寄りは、この場所の立ち寄りの事実から消える（ほかの場所の事実に入る）。
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(2))))

    place.reconcileWithStops(PlaceStops.NONE, now)

    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `その立ち寄りの到着を入れた日時より前へ直す_行きたいに戻る`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(2))))

    place.reconcileWithStops(stops(uuid(10) to t0), now)

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `同じ場所のほかの立ち寄りとまとめて残る立ち寄りを指す_行ったのまま`() {
    // まとめると、履歴は残る立ち寄りへ指し直される（DAO の repointStops）。その到着が入れた日時以降なら失っていない。
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(20), wishedAt = wishedAt, fulfilledAt = at(2))))

    assertFalse(place.reconcileWithStops(stops(uuid(20) to at(1)), now))

    assertEquals(uuid(1), place.fulfillments.single().rowId)
    assertNull(place.wish)
  }

  @Test
  fun `入れた後の立ち寄りがほかにも残っている_残った最初の立ち寄りで終わり直す`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(2), priority = Priority.HIGH)))

    assertTrue(place.reconcileWithStops(stops(uuid(12) to at(9), uuid(11) to at(5)), now))

    assertNull(place.wish)
    val round = place.fulfillments.single()
    assertEquals(StopId(uuid(11)), round.stopId)
    assertEquals(at(5), round.fulfilledAt)
    assertEquals(wishedAt, round.wishedAt)
    assertEquals(Priority.HIGH, round.priority)
  }

  @Test
  fun `その場所をもう入れ直して今行きたい_履歴のその回が消えるだけ`() {
    val rewishedAt = Instant.parse("2026-08-01T00:00:00Z")
    val place = testPlace(
      wish = Wish(uuid(7), Priority.MEDIUM, rewishedAt, rewishedAt),
      fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(2))),
    )

    assertTrue(place.reconcileWithStops(PlaceStops.NONE, now))

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(Wish(uuid(7), Priority.MEDIUM, rewishedAt, rewishedAt), place.wish)
  }

  @Test
  fun `失った回が2つ以上_どの回も消え最後の回を戻す`() {
    val first = Instant.parse("2026-03-01T00:00:00Z")
    val place = testPlace(
      fulfillments = listOf(
        stopRound(uuid(1), stopId = uuid(10), wishedAt = first, fulfilledAt = Instant.parse("2026-04-01T00:00:00Z"), priority = Priority.LOW),
        stopRound(uuid(2), stopId = uuid(11), wishedAt = wishedAt, fulfilledAt = at(2), priority = Priority.HIGH),
      ),
    )

    place.reconcileWithStops(PlaceStops.NONE, now)

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(Wish(place.wish!!.rowId, Priority.HIGH, wishedAt, now), place.wish)
  }

  @Test
  fun `後の回が残っていれば前の回を失っても戻さない`() {
    // 戻すと、後の回と同じ立ち寄りで二重に数えてしまう。
    val first = Instant.parse("2026-03-01T00:00:00Z")
    val place = testPlace(
      fulfillments = listOf(
        stopRound(uuid(1), stopId = uuid(10), wishedAt = first, fulfilledAt = Instant.parse("2026-04-01T00:00:00Z")),
        stopRound(uuid(2), stopId = uuid(11), wishedAt = wishedAt, fulfilledAt = at(2)),
      ),
    )

    place.reconcileWithStops(stops(uuid(11) to at(2)), now)

    assertEquals(listOf(uuid(2)), place.fulfillments.map { it.rowId })
    assertNull(place.wish)
  }

  @Test
  fun `記録なしで行った回は立ち寄りと関係ないので戻らない`() {
    val place = testPlace(fulfillments = listOf(WishFulfillment(uuid(1), Priority.LOW, wishedAt, null, WishFulfillmentSource.UNRECORDED, null)))

    assertFalse(place.reconcileWithStops(PlaceStops.NONE, now))

    assertEquals(1, place.fulfillments.size)
    assertNull(place.wish)
  }

  @Test
  fun `立ち寄りの事実が変わらなければ何も変えない`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(2))))

    assertFalse(place.reconcileWithStops(stops(uuid(10) to at(2)), now))

    assertTrue(place.events().isEmpty())
  }

  // ---- 記録なしで行った（docs/specs/places.md の「行ったで終える」・adr/0064） ----

  @Test
  fun `記録なしで行った_履歴に1回残り立ち寄りの無い場所は訪問済みの印も付く`() {
    val place = wished()
    val day = LocalDate.of(2026, 7, 4)

    assertEquals(Place.FulfillResult.FULFILLED, place.fulfillWithoutRecord(uuid(5), Priority.LOW, VisitDate.of(day, LocalDate.of(2026, 12, 10)), ZoneOffset.UTC, PlaceStops.NONE, now))

    assertNull(place.wish)
    val round = place.fulfillments.single()
    assertEquals(WishFulfillmentSource.UNRECORDED, round.source)
    assertEquals(Instant.parse("2026-07-04T00:00:00Z"), round.fulfilledAt)
    assertEquals(Priority.LOW, round.priority)
    assertNull(round.stopId)
    assertEquals(now, place.visitedMarkedAt)
    assertEquals(listOf(WishFulfilled(place.id)), place.events())
  }

  @Test
  fun `記録なしで行った_日付が分からなければ日付なしで残る`() {
    val place = wished()

    place.fulfillWithoutRecord(uuid(5), Priority.HIGH, null, ZoneOffset.UTC, PlaceStops.NONE, now)

    assertNull(place.fulfillments.single().fulfilledAt)
  }

  @Test
  fun `記録なしで行った_立ち寄りのある場所には訪問済みの印を付けない`() {
    val place = wished()

    place.fulfillWithoutRecord(uuid(5), Priority.HIGH, null, ZoneOffset.UTC, stops(uuid(10) to t0), now)

    assertNull(place.visitedMarkedAt)
  }

  @Test
  fun `記録なしで行った_もう付いている印の日時はそのまま`() {
    val marked = Instant.parse("2026-02-01T00:00:00Z")
    val place = testPlace(wish = Wish(uuid(5), Priority.HIGH, wishedAt, wishedAt), visitedMarkedAt = marked)

    place.fulfillWithoutRecord(uuid(5), Priority.HIGH, null, ZoneOffset.UTC, PlaceStops.NONE, now)

    assertEquals(marked, place.visitedMarkedAt)
  }

  @Test
  fun `行った_見せていた回がもう今の回でなければ_行きたいには触らず_立ち寄りの無い場所なら訪問済みの印だけ付ける`() {
    // 先に終わって行きたいでなくなっていた・ほかで入れ直して別の回（uuid(5)）になっていた。
    listOf(testPlace(), wished()).forEach { place ->
      val wish = place.wish

      assertEquals(Place.FulfillResult.ALREADY_ENDED, place.fulfillWithoutRecord(uuid(99), Priority.HIGH, null, ZoneOffset.UTC, PlaceStops.NONE, now))

      assertTrue(place.fulfillments.isEmpty())
      assertEquals(wish, place.wish)
      assertEquals(now, place.visitedMarkedAt)
    }
  }

  @Test
  fun `行った_先に立ち寄りで終わっていれば_選んだ立ち寄りがあっても二重に数えず_印も付けない`() {
    val place = testPlace(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = wishedAt, fulfilledAt = at(1))))

    assertEquals(
      Place.FulfillResult.ALREADY_ENDED,
      place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(11)), stops(uuid(10) to at(1), uuid(11) to t0), now),
    )

    assertEquals(1, place.fulfillments.size)
    assertNull(place.visitedMarkedAt)
  }

  @Test
  fun `記録なしで行った回の後に立ち寄りを消しても戻らない`() {
    val place = wished()
    place.fulfillWithoutRecord(uuid(5), Priority.HIGH, null, ZoneOffset.UTC, PlaceStops.NONE, now)

    assertFalse(place.reconcileWithStops(PlaceStops.NONE, now))

    assertNull(place.wish)
  }

  // ---- 立ち寄りを選んで行った（docs/specs/places.md の「行ったで終える」・adr/0082） ----

  @Test
  fun `入れる前の立ち寄りを選ぶ_行きたいは外れその立ち寄りを指す回が残る`() {
    val place = wished()
    // 入れる前の立ち寄り（t0）だけがある。
    val facts = stops(uuid(10) to t0)

    assertEquals(Place.FulfillResult.FULFILLED, place.fulfillAtChosenStop(uuid(5), Priority.LOW, StopId(uuid(10)), facts, now))

    assertNull(place.wish)
    val round = place.fulfillments.single()
    assertEquals(WishFulfillmentSource.CHOSEN_STOP, round.source)
    assertEquals(StopId(uuid(10)), round.stopId)
    // 行った日時はその到着、優先度は渡した値、入れた日時はその回のもの。
    assertEquals(t0, round.fulfilledAt)
    assertEquals(Priority.LOW, round.priority)
    assertEquals(wishedAt, round.wishedAt)
    // 立ち寄りのある場所なので、手動の印は付けない。
    assertNull(place.visitedMarkedAt)
    assertEquals(listOf(WishFulfilled(place.id)), place.events())
  }

  @Test
  fun `選んで結び付けた回は_入れる前の立ち寄りでも見直しで戻らない`() {
    val place = wished()
    val facts = stops(uuid(10) to t0)
    place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), facts, now)
    place.events()

    assertFalse(place.reconcileWithStops(facts, now))

    assertNull(place.wish)
    assertEquals(WishFulfillmentSource.CHOSEN_STOP, place.fulfillments.single().source)
  }

  @Test
  fun `選んだ立ち寄りを消す_履歴のその回が消え行きたいに戻る`() {
    val place = wished(priority = Priority.MEDIUM)
    place.fulfillAtChosenStop(uuid(5), Priority.MEDIUM, StopId(uuid(10)), stops(uuid(10) to t0), now)
    place.events()

    assertTrue(place.reconcileWithStops(PlaceStops.NONE, now))

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(Wish(place.wish!!.rowId, Priority.MEDIUM, wishedAt, now), place.wish)
    assertEquals(listOf(WishRestored(place.id)), place.events())
  }

  @Test
  fun `選んだ立ち寄りをほかの場所へ付け替える_行きたいに戻る`() {
    val place = wished()
    place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), stops(uuid(10) to t0, uuid(11) to t0), now)

    // 付け替えた立ち寄りは、この場所の事実から消える。
    place.reconcileWithStops(stops(uuid(11) to t0), now)

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `選んだ立ち寄りをまとめて残る立ち寄りを指す_行ったのまま`() {
    val place = wished()
    place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), stops(uuid(10) to t0), now)

    assertTrue(place.repointFulfillments(setOf(StopId(uuid(10))), StopId(uuid(20))))
    assertFalse(place.reconcileWithStops(stops(uuid(20) to t0), now))

    assertEquals(StopId(uuid(20)), place.fulfillments.single().stopId)
    assertNull(place.wish)
  }

  @Test
  fun `前の回の立ち寄りと選んだ立ち寄りをまとめる_後の回は戻り同じ訪問を2回に数えない`() {
    // 前の回（入れた日時は t0）は 3 月のお出掛けの uuid(10) で終わった。6 月に入れ直した後、同じお出掛けの uuid(11) を選んで終えた。
    val march = Instant.parse("2026-03-01T10:00:00Z")
    val place = wished(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = t0, fulfilledAt = march)))
    assertEquals(Place.FulfillResult.FULFILLED, place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(11)), stops(uuid(10) to march, uuid(11) to march), now))
    place.events()

    // uuid(11) を uuid(10) にまとめる。
    assertTrue(place.repointFulfillments(setOf(StopId(uuid(11))), StopId(uuid(10))))
    assertTrue(place.reconcileWithStops(stops(uuid(10) to march), now))

    // 前の回だけが残り、後の回（選んだ回）は行きたいに戻る。
    assertEquals(uuid(1), place.fulfillments.single().rowId)
    assertEquals(wishedAt, place.wish?.wishedAt)
    assertEquals(Priority.HIGH, place.wish?.priority)
  }

  @Test
  fun `まとめて同じ立ち寄りを指すことになり_先の回の到着が入れた日時より前になったら_選んだ回を残す`() {
    // 先の回は uuid(11)（入れた後）で終わった。入れ直した後、入れる前の uuid(10) を選んで終えた。
    val place = testPlace(
      fulfillments = listOf(
        stopRound(uuid(1), stopId = uuid(11), wishedAt = wishedAt, fulfilledAt = wishedAt.plusSeconds(3600)),
        WishFulfillment(uuid(2), Priority.HIGH, wishedAt.plusSeconds(7200), wishedAt.minusSeconds(3600), WishFulfillmentSource.CHOSEN_STOP, StopId(uuid(10))),
      ),
    )

    // uuid(11) を uuid(10) にまとめる。残る到着は、先の回が入れた日時より前。
    assertTrue(place.repointFulfillments(setOf(StopId(uuid(11))), StopId(uuid(10))))
    assertTrue(place.reconcileWithStops(stops(uuid(10) to wishedAt.minusSeconds(3600)), now))

    assertEquals(uuid(2), place.fulfillments.single().rowId)
    assertNull(place.wish)
  }

  @Test
  fun `ほかの回がもう指している立ち寄りは選べない`() {
    // 前の回（入れた日時は t0）が uuid(10) で終わっている。いまの行きたいはその後に入れ直したもの。
    val place = wished(fulfillments = listOf(stopRound(uuid(1), stopId = uuid(10), wishedAt = t0, fulfilledAt = at(1))))

    assertEquals(Place.FulfillResult.STOP_UNAVAILABLE, place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), stops(uuid(10) to at(1)), now))

    assertEquals(1, place.fulfillments.size)
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `その場所の立ち寄りでなければ選べない`() {
    val place = wished()

    assertEquals(Place.FulfillResult.STOP_UNAVAILABLE, place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), stops(uuid(11) to t0), now))

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `立ち寄りを選んで行った_いま行きたいでなければ履歴に残さない`() {
    val place = testPlace()

    assertEquals(Place.FulfillResult.ALREADY_ENDED, place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), stops(uuid(10) to t0), now))

    assertTrue(place.fulfillments.isEmpty())
  }

  // ---- 履歴から行きたいに戻す（docs/specs/places.md の「行ったで終える」・adr/0082） ----

  private fun handRound(id: Uuid, source: WishFulfillmentSource, wishedAt: Instant, priority: Priority = Priority.LOW) = WishFulfillment(id, priority, wishedAt, null, source, if (source == WishFulfillmentSource.CHOSEN_STOP) StopId(uuid(10)) else null)

  @Test
  fun `記録なしで行った最後の回を戻す_その回が消えその回の優先度と入れた日時で行きたいに戻り_訪問済みの印は残る`() {
    val place = wished(priority = Priority.MEDIUM)
    place.fulfillWithoutRecord(uuid(5), Priority.LOW, null, ZoneOffset.UTC, PlaceStops.NONE, now)
    place.events()
    val round = place.fulfillments.single()

    assertEquals(Place.UndoFulfillmentResult.RESTORED, place.undoFulfillment(round.rowId, Priority.LOW, PlaceStops.NONE, now))

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(Priority.LOW, place.wish?.priority)
    assertEquals(wishedAt, place.wish?.wishedAt)
    assertEquals(now, place.visitedMarkedAt)
    assertEquals(listOf(WishRestored(place.id)), place.events())
  }

  @Test
  fun `選んで結び付けた最後の回も戻せる`() {
    val place = wished()
    place.fulfillAtChosenStop(uuid(5), Priority.HIGH, StopId(uuid(10)), stops(uuid(10) to t0), now)

    assertEquals(Place.UndoFulfillmentResult.RESTORED, place.undoFulfillment(place.fulfillments.single().rowId, Priority.LOW, PlaceStops.NONE, now))

    assertTrue(place.fulfillments.isEmpty())
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `立ち寄りで自動に終わった回は戻せない`() {
    val round = stopRound(uuid(20), uuid(10), wishedAt, at(5))
    val place = testPlace(fulfillments = listOf(round))

    assertEquals(Place.UndoFulfillmentResult.REFUSED, place.undoFulfillment(round.rowId, Priority.LOW, PlaceStops.NONE, now))

    assertEquals(listOf(round), place.fulfillments)
    assertNull(place.wish)
  }

  @Test
  fun `最後に入れた回でなければ戻せない`() {
    val older = handRound(uuid(20), WishFulfillmentSource.UNRECORDED, t0)
    val newer = handRound(uuid(21), WishFulfillmentSource.UNRECORDED, wishedAt)
    val place = testPlace(fulfillments = listOf(older, newer))

    assertEquals(Place.UndoFulfillmentResult.REFUSED, place.undoFulfillment(older.rowId, Priority.LOW, PlaceStops.NONE, now))

    assertEquals(2, place.fulfillments.size)
    assertNull(place.wish)
  }

  @Test
  fun `いま行きたいなら戻せない`() {
    val round = handRound(uuid(20), WishFulfillmentSource.UNRECORDED, t0)
    val place = wished(fulfillments = listOf(round))

    assertEquals(Place.UndoFulfillmentResult.REFUSED, place.undoFulfillment(round.rowId, Priority.LOW, PlaceStops.NONE, now))

    assertEquals(listOf(round), place.fulfillments)
    assertEquals(uuid(5), place.wish?.rowId)
  }

  @Test
  fun `戻した行きたいの優先度は渡した値になる`() {
    val round = handRound(uuid(20), WishFulfillmentSource.UNRECORDED, wishedAt, priority = Priority.LOW)
    val place = testPlace(fulfillments = listOf(round))

    assertEquals(Place.UndoFulfillmentResult.RESTORED, place.undoFulfillment(round.rowId, Priority.HIGH, PlaceStops.NONE, now))

    assertEquals(Priority.HIGH, place.wish?.priority)
    assertEquals(wishedAt, place.wish?.wishedAt)
  }

  @Test
  fun `入れた後の立ち寄りがもうある回を戻すと_渡した優先度でその立ち寄りの行ったになる`() {
    val round = handRound(uuid(20), WishFulfillmentSource.UNRECORDED, wishedAt, priority = Priority.LOW)
    val place = testPlace(fulfillments = listOf(round))

    assertEquals(Place.UndoFulfillmentResult.FULFILLED_AGAIN, place.undoFulfillment(round.rowId, Priority.HIGH, stops(uuid(10) to at(5)), now))

    assertNull(place.wish)
    val again = place.fulfillments.single()
    assertEquals(StopId(uuid(10)), again.stopId)
    assertEquals(Priority.HIGH, again.priority)
  }

  // ---- 編集部で見せていた回だけを直す（docs/specs/places.md の「編集して保存する」・adr/0066） ----

  @Test
  fun `見せていた回が今の回なら_優先度を変える・外すが効く`() {
    val place = wished(priority = Priority.LOW)

    place.changeWishPriority(uuid(5), Priority.HIGH, now)
    assertEquals(Wish(uuid(5), Priority.HIGH, wishedAt, now), place.wish)

    place.removeWish(uuid(5))
    assertNull(place.wish)
  }

  @Test
  fun `見せていた回がもう今の回でなければ_優先度も変えず外しもしない`() {
    val place = wished(priority = Priority.LOW)
    val before = place.wish

    place.changeWishPriority(uuid(99), Priority.HIGH, now)
    place.removeWish(uuid(99))

    assertEquals(before, place.wish)
  }

  // ---- 訪問済みの印（adr/0020） ----

  @Test
  fun `訪問済みの印は行きたいと独立に付け外しできる`() {
    val place = wished()

    place.markVisited(true, PlaceStops.NONE, now)
    assertEquals(now, place.visitedMarkedAt)
    assertEquals(uuid(5), place.wish?.rowId)

    place.markVisited(false, PlaceStops.NONE, now)
    assertNull(place.visitedMarkedAt)
  }

  @Test
  fun `立ち寄りのある場所の訪問済みの印は付け外ししない`() {
    val marked = Instant.parse("2026-02-01T00:00:00Z")
    val place = testPlace(visitedMarkedAt = marked)

    place.markVisited(false, stops(uuid(10) to t0), now)

    assertEquals(marked, place.visitedMarkedAt)
  }

  // ---- 名前・メモ・施設・地域 ----

  @Test
  fun `名前とメモを直すと更新日時が変わり_同じなら何もしない`() {
    val place = testPlace(name = "カフェ")

    place.rename(PlaceName.of(" カフェ "), now)
    assertEquals(t0, place.updatedAt)
    assertTrue(place.events().isEmpty())

    place.editNote(Note.of("メモ"), now)
    assertEquals(now, place.updatedAt)
    assertEquals(listOf(PlaceEdited(place.id)), place.events())
  }

  @Test
  fun `未命名のときだけ名前を付ける`() {
    val named = testPlace(name = "前の名前")
    named.nameIfUnnamed(PlaceName.of("新しい名前"), now)
    assertEquals("前の名前", named.name?.value)

    val unnamed = testPlace()
    unnamed.nameIfUnnamed(PlaceName.of("新しい名前"), now)
    assertEquals("新しい名前", unnamed.name?.value)
  }

  @Test
  fun `施設に紐付けると解決の状態が新しくなり_確認待ちも消える`() {
    val place = testPlace()
    place.refuseFacility("gp-1", t0)
    assertEquals("gp-1", place.resolution?.sameFacilityGooglePlaceId)
    assertNull(place.facility)

    place.linkFacility(FacilityLink("gp-2", "神社"), now)

    assertEquals(FacilityLink("gp-2", "神社"), place.facility)
    assertEquals(FacilityResolution(now), place.resolution)
  }

  @Test
  fun `確認待ちの場所を別のまま残すと_残す印が付き_どの施設かは覚えたまま`() {
    val place = testPlace()
    place.refuseFacility("gp-1", t0)

    assertTrue(place.keepSeparate(now))

    assertEquals(FacilityResolution(t0, sameFacilityGooglePlaceId = "gp-1", keptSeparate = true), place.resolution)
    assertFalse("もう残すと決めていれば何もしない", place.keepSeparate(now))
  }

  @Test
  fun `施設を選んだ直後で解決の記録が無い場所も_別のまま残すと印だけの記録ができる`() {
    val place = testPlace()

    assertTrue(place.keepSeparate(now))

    assertEquals(FacilityResolution(now, keptSeparate = true), place.resolution)
  }

  @Test
  fun `見つからなかった記録や施設のある場所も_別のまま残すと印が付き_施設情報はそのまま`() {
    val noMatch = testPlace(resolution = FacilityResolution(t0))
    assertTrue(noMatch.keepSeparate(now))
    assertEquals(FacilityResolution(t0, keptSeparate = true), noMatch.resolution)

    val linked = testPlace(facility = FacilityLink("gp-1", "神社"), resolution = FacilityResolution(t0))
    assertTrue(linked.keepSeparate(now))
    assertEquals(FacilityLink("gp-1", "神社"), linked.facility)
    assertEquals(FacilityResolution(t0, keptSeparate = true), linked.resolution)
  }

  @Test
  fun `施設名が分かっていれば登録で施設情報を上書きしない`() {
    val place = testPlace(facility = FacilityLink("gp-1", "神社", "住所"))

    place.linkFacilityIfUnnamed(FacilityLink("gp-1", "スタバ"), now)

    assertEquals("神社", place.facility?.name)
  }

  @Test
  fun `地域を引くと地域と引いた日時が入り_更新日時は変えない`() {
    val place = testPlace()
    val region = PlaceRegion("JP", "東京都", "千代田区")

    place.resolveRegion(region, now)

    assertEquals(Place.ResolvedRegion(region, now), place.region)
    assertEquals(t0, place.updatedAt)
  }
}
