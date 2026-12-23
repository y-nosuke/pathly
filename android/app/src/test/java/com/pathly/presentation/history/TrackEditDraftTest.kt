package com.pathly.presentation.history

import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.usecase.NewStop
import com.pathly.domain.usecase.NewStopPlace
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.domain.usecase.StopPlaceTarget
import com.pathly.domain.usecase.TrackEdit
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 経路詳細の下書き（→ docs/specs/screens.md の「保存」・adr/0081）。
 * 溜めた操作を一つ戻す・進めること、画面に見せる姿が保存のときと同じ決まり（集約）で作られることを見る。
 */
class TrackEditDraftTest {

  private val rename = TrackEdit.Rename("鎌倉")
  private val favorite = TrackEdit.ChangeFavorite(true)

  // ---- 一つ戻す・進める ----

  @Test
  fun `戻すと進めるに積み_新しい操作をすると進めるは捨てる`() {
    val draft = TrackEditDraft().with(rename).with(favorite).undone()

    assertEquals(listOf(rename), draft.edits)
    assertTrue(draft.canRedo)
    assertEquals(listOf(rename, favorite), draft.redone().edits)

    val other = draft.with(TrackEdit.Rename("江ノ島"))
    assertFalse(other.canRedo)
  }

  @Test
  fun `戻せるのは新しい方から50まで`() {
    var draft = TrackEditDraft()
    repeat(TRACK_UNDO_LIMIT + 5) { draft = draft.with(TrackEdit.Rename("名前$it")) }

    repeat(TRACK_UNDO_LIMIT) { draft = draft.undone() }

    assertFalse(draft.canUndo)
    // 戻せない分も下書きには残る（操作の列そのものが下書き）。
    assertEquals(5, draft.edits.size)
  }

  @Test
  fun `保存中は操作も戻す進めるも受け付けない`() {
    val saving = TrackEditDraft().with(rename).copy(isSaving = true)

    assertEquals(saving, saving.with(favorite))
    assertFalse(saving.canUndo)
    assertEquals(saving, saving.undone())
  }

  // ---- 見せる姿 ----

  private val track = TrackView(id = uuid(1), startTime = Date(0), endTime = Date(1), isActive = false, name = "前の名前", createdAt = Date(0), updatedAt = Date(0))

  private fun place(id: Uuid, name: String) = PlaceView(id, name, 35.0, 139.0, null, null, null, null, null, Date(0), Date(0))

  private fun stop(id: Uuid, place: PlaceView, arrivalMin: Long, departureMin: Long = arrivalMin + 10, note: String? = null) = StopView(
    id = id,
    place = place,
    trackId = uuid(1),
    arrivalTime = Date(arrivalMin * 60_000),
    departureTime = Date(departureMin * 60_000),
    note = note,
  )

  private val cafe = place(uuid(10), "カフェ")
  private val park = place(uuid(20), "公園")
  private val saved = listOf(stop(uuid(1), cafe, 60, note = "朝"), stop(uuid(2), cafe, 80, note = "昼"), stop(uuid(3), park, 100))

  private fun minutes(m: Long): Instant = Instant.ofEpochMilli(m * 60_000)

  @Test
  fun `操作が無ければ保存済みの姿で_変更なし`() = runTest {
    val preview = previewTrackEdits(track, saved, emptyList(), emptyList())

    assertEquals("前の名前", preview.name)
    assertEquals(saved, preview.stops)
    assertFalse(preview.hasChanges)
  }

  @Test
  fun `まとめる・消す・名前は_保存と同じ決まりで見せる`() = runTest {
    val preview = previewTrackEdits(
      track,
      saved,
      listOf(TrackEdit.MergeStops(setOf(StopId(uuid(1)), StopId(uuid(2)))), TrackEdit.RemoveStops(setOf(StopId(uuid(3)))), TrackEdit.Rename(" 鎌倉 ")),
      emptyList(),
    )

    assertEquals("鎌倉", preview.name)
    assertEquals(listOf(uuid(1)), preview.stops.map { it.id })
    assertEquals(Date(60 * 60_000), preview.stops.single().arrivalTime)
    assertEquals(Date(90 * 60_000), preview.stops.single().departureTime)
    assertEquals("朝\n昼", preview.stops.single().note)
    assertTrue(preview.hasChanges)
  }

  @Test
  fun `違う場所はまとめられず_姿は変わらない`() = runTest {
    val preview = previewTrackEdits(track, saved, listOf(TrackEdit.MergeStops(setOf(StopId(uuid(1)), StopId(uuid(3))))), emptyList())

    assertEquals(saved, preview.stops)
    assertFalse(preview.hasChanges)
  }

  @Test
  fun `戻して保存済みと同じになれば_変更なし`() = runTest {
    val preview = previewTrackEdits(track, saved, listOf(TrackEdit.Rename("鎌倉"), TrackEdit.Rename("前の名前")), emptyList())

    assertFalse(preview.hasChanges)
  }

  @Test
  fun `足した立ち寄りは_場所が保存のときに決まる行として出る`() = runTest {
    val added = StopId(uuid(50))
    val preview = previewTrackEdits(
      track,
      saved,
      listOf(
        TrackEdit.AddStops(listOf(NewStop(added, StayPeriod(minutes(200), minutes(210)), NewStopPlace.manual(35.5, 139.5, "神社", null, null, pointedOnMap = true)))),
        TrackEdit.EditStopNote(added, Note.of("お参り")),
      ),
      emptyList(),
    )

    val row = preview.stops.last()
    assertEquals(uuid(50), row.id)
    assertEquals("神社", row.place.displayName)
    assertEquals("お参り", row.note)
    assertEquals(setOf(uuid(50)), preview.pendingPlaceStopIds)
  }

  @Test
  fun `登録済みの場所へ選び直すと_その場所の名前で出て_場所は決まっている`() = runTest {
    val shrine = RegisteredPlace(placeId = uuid(30), name = "八幡宮", latitude = 35.3, longitude = 139.5)

    val preview = previewTrackEdits(track, saved, listOf(TrackEdit.ReassignStop(StopId(uuid(3)), StopPlaceChoice.Existing(uuid(30)))), listOf(shrine))

    assertEquals("八幡宮", preview.stops.last().place.displayName)
    assertEquals(PlaceId(uuid(30)).value, preview.stops.last().place.id)
    assertTrue(preview.pendingPlaceStopIds.isEmpty())
  }

  @Test
  fun `今の場所のままの選び直しは_変更なし`() = runTest {
    val preview = previewTrackEdits(track, saved, listOf(TrackEdit.ReassignStop(StopId(uuid(3)), StopPlaceChoice.Existing(uuid(20)))), emptyList())

    assertFalse(preview.hasChanges)
  }

  @Test
  fun `足した立ち寄りのピンを選ぶと_その立ち寄りと同じ仮の場所になり_足した方を消すと飛ばす`() = runTest {
    val a = StopId(uuid(50))
    val addA = TrackEdit.AddStops(listOf(NewStop(a, StayPeriod(minutes(200), minutes(210)), NewStopPlace.manual(35.5, 139.5, "神社", null, null, pointedOnMap = true))))
    val addB = TrackEdit.AddStops(listOf(NewStop(StopId(uuid(51)), StayPeriod(minutes(300), minutes(310)), NewStopPlace.Existing(PlaceId(a.value)))))

    val preview = previewTrackEdits(track, saved, listOf(addA, addB), emptyList())
    assertEquals("神社", preview.stops.last().place.displayName)
    assertEquals(setOf(uuid(50), uuid(51)), preview.pendingPlaceStopIds)

    // A を消してから B を足した: 選んだ仮の場所はもう無いので、保存と同じく足さない。
    val removed = previewTrackEdits(track, saved, listOf(addA, TrackEdit.RemoveStops(setOf(a)), addB), emptyList())
    assertEquals(saved.map { it.id }, removed.stops.map { it.id })
  }

  @Test
  fun `消された登録済みの場所を選んだ操作は_保存と同じく飛ばす`() = runTest {
    val preview = previewTrackEdits(track, saved, listOf(TrackEdit.ReassignStop(StopId(uuid(3)), StopPlaceChoice.Existing(uuid(30)))), emptyList())

    assertFalse(preview.hasChanges)
  }

  @Test
  fun `メモに前後の空白がある立ち寄りでも_戻せば変更なし`() = runTest {
    val stops = listOf(stop(uuid(1), place(uuid(10), "カフェ"), arrivalMin = 60, note = " メモ "))

    val preview = previewTrackEdits(track, stops, listOf(TrackEdit.Rename("鎌倉"), TrackEdit.Rename("前の名前")), emptyList())

    assertFalse(preview.hasChanges)
  }

  @Test
  fun `出発が到着より前の立ち寄りがあっても_落ちずに到着に揃えて出す`() = runTest {
    val stops = listOf(stop(uuid(1), place(uuid(10), "カフェ"), arrivalMin = 60, departureMin = 50))

    val preview = previewTrackEdits(track, stops, listOf(TrackEdit.Rename("鎌倉")), emptyList())

    assertEquals(Date(60 * 60_000), preview.stops.single().departureTime)
  }

  // ---- 立ち寄りの行から直す場所の名前・行きたい ----

  private val parkTarget = StopPlaceTarget.Registered(PlaceId(uuid(20)))

  private fun registered(id: Int, name: String, wishlisted: Boolean = false, fulfilled: Int = 0) = RegisteredPlace(uuid(id), name, 35.0, 139.0, isWishlisted = wishlisted, fulfilledWishCount = fulfilled)

  private fun addPointed(id: Int, name: String) = TrackEdit.AddStops(
    listOf(NewStop(StopId(uuid(id)), StayPeriod(minutes(200L + id), minutes(210L + id)), NewStopPlace.manual(35.5, 139.5, name, null, null, pointedOnMap = true))),
  )

  @Test
  fun `場所の名前を変えると_その場所の行が全部変わり_戻せば変更なし`() = runTest {
    val before = saved.first { it.place.id == uuid(20) }.place.name
    val renamed = previewTrackEdits(track, saved, listOf(TrackEdit.RenamePlace(parkTarget, PlaceName.of("別名"))), emptyList())
    assertTrue(renamed.hasChanges)
    assertTrue(renamed.stops.filter { it.place.id == uuid(20) }.all { it.place.displayName == "別名" })

    val back = previewTrackEdits(track, saved, listOf(TrackEdit.RenamePlace(parkTarget, PlaceName.of("別名")), TrackEdit.RenamePlace(parkTarget, PlaceName.of(before))), emptyList())
    assertFalse(back.hasChanges)
  }

  @Test
  fun `旗は保存済みと違うものだけを出し_付け直せば変更なし`() = runTest {
    val places = listOf(registered(20, "店", wishlisted = true, fulfilled = 1))

    val off = previewTrackEdits(track, saved, listOf(TrackEdit.ChangeWish(parkTarget, false)), places)
    assertTrue(off.hasChanges)
    // 行きたいで行ったことがある場所は、外すとチェック付きの旗に戻る。
    assertEquals(mapOf(uuid(20) to WishlistFlag.FULFILLED), off.wishlistFlags)

    val on = previewTrackEdits(track, saved, listOf(TrackEdit.ChangeWish(parkTarget, false), TrackEdit.ChangeWish(parkTarget, true)), places)
    assertFalse(on.hasChanges)
  }

  @Test
  fun `旗や名前を直した場所の立ち寄りを消しても_場所の変更は残る`() = runTest {
    val stop = saved.first { it.place.id == uuid(20) }
    val edits = listOf(TrackEdit.RenamePlace(parkTarget, PlaceName.of("別名")), TrackEdit.ReassignStop(StopId(stop.id), StopPlaceChoice.Existing(uuid(30))), TrackEdit.ReassignStop(StopId(stop.id), StopPlaceChoice.Existing(uuid(20))))

    assertTrue(previewTrackEdits(track, saved, edits, listOf(registered(20, "店"), registered(30, "八幡宮"))).hasChanges)
  }

  @Test
  fun `足したばかりの立ち寄りにも_旗と名前を付けられる`() = runTest {
    val target = StopPlaceTarget.OfStop(StopId(uuid(50)))

    val preview = previewTrackEdits(track, saved, listOf(addPointed(50, "神社"), TrackEdit.RenamePlace(target, PlaceName.of("八幡宮")), TrackEdit.ChangeWish(target, true)), emptyList())

    assertEquals("八幡宮", preview.stops.last().place.displayName)
    assertEquals(mapOf(preview.stops.last().place.id to WishlistFlag.ACTIVE), preview.wishlistFlags)
  }

  @Test
  fun `仮の場所を分け合う立ち寄りの片方が離れても_残った方は同じ場所のまま`() = runTest {
    val a = StopId(uuid(50))
    val shared = listOf(
      addPointed(50, "神社"),
      TrackEdit.AddStops(listOf(NewStop(StopId(uuid(51)), StayPeriod(minutes(300), minutes(310)), NewStopPlace.Existing(PlaceId(a.value))))),
      TrackEdit.ChangeWish(StopPlaceTarget.OfStop(a), true),
    )
    val leaving = listOf(
      TrackEdit.RemoveStops(setOf(a)),
      TrackEdit.ReassignStop(a, StopPlaceChoice.New("別の店", Coordinate(35.6, 139.6))),
    )
    for (leave in leaving) {
      val preview = previewTrackEdits(track, saved, shared + leave, emptyList())
      val rest = preview.stops.first { it.id == uuid(51) }
      assertEquals("神社", rest.place.displayName)
      // 仮の場所の id は残った立ち寄りの id になり、保存のときにその立ち寄りの場所に読み替えられる。
      assertEquals(uuid(51), rest.place.id)
      assertEquals(mapOf(uuid(51) to WishlistFlag.ACTIVE), preview.wishlistFlags)
    }
  }
}
