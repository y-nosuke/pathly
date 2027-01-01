package com.pathly.presentation.places

import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.usecase.PlaceChanges
import com.pathly.domain.usecase.WishEdit
import com.pathly.domain.usecase.WishVisit
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/** 編集部の値と、見せていた保存済みの値の差分（→ docs/specs/places.md の「編集して保存する」・adr/0094）。 */
class PlaceEditsTest {
  private val round = uuid(10)

  private fun item(
    name: String? = null,
    note: String? = null,
    wishlistId: Uuid? = null,
    priority: Priority? = null,
    markedVisitedAt: Date? = null,
    visitCount: Int = 0,
  ) = PlaceListItem(
    place = PlaceView(
      id = uuid(1),
      name = name,
      latitude = 35.0,
      longitude = 139.0,
      note = note,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = wishlistId,
    priority = priority,
    markedVisitedAt = markedVisitedAt,
    visitCount = visitCount,
  )

  /** [item] を開いて何も触っていない値。 */
  private fun untouched(item: PlaceListItem) = PlaceEdits(
    name = item.place.name.orEmpty(),
    note = item.note.orEmpty(),
    wishlist = item.wishlistId != null,
    priority = item.priority ?: Priority.MEDIUM,
    visited = item.isVisited,
  )

  @Test
  fun `何も触っていなければ何も変えない`() {
    listOf(item(), item(wishlistId = round, priority = Priority.HIGH), item(markedVisitedAt = Date(0))).forEach {
      assertEquals(PlaceChanges(), untouched(it).changesFrom(it))
    }
  }

  @Test
  fun `触った項目だけが入る_空にした名前とメモは空文字で渡す`() {
    val item = item(name = "カフェ", note = "静か")
    val link = PlaceSearchResult("g-1", "喫茶店", null, null, 35.0, 139.0)

    assertEquals(PlaceChanges(name = ""), untouched(item).copy(name = "").changesFrom(item))
    assertEquals(PlaceChanges(note = ""), untouched(item).copy(note = "").changesFrom(item))
    assertEquals(PlaceChanges(visited = true, link = link), untouched(item).copy(visited = true, link = link).changesFrom(item))
  }

  @Test
  fun `行きたいでない場所_入れる・履歴から戻す`() {
    val item = item()
    val on = untouched(item).copy(wishlist = true, priority = Priority.LOW)

    assertEquals(PlaceChanges(wish = WishEdit.Add(Priority.LOW)), on.changesFrom(item))
    assertEquals(PlaceChanges(wish = WishEdit.Restore(uuid(20), Priority.LOW)), on.copy(undoFulfillmentId = uuid(20)).changesFrom(item))
  }

  @Test
  fun `行きたいの場所_優先度を変える・外すは見せていた回を持つ`() {
    val item = item(wishlistId = round, priority = Priority.HIGH)

    assertEquals(PlaceChanges(wish = WishEdit.ChangePriority(round, Priority.LOW)), untouched(item).copy(priority = Priority.LOW).changesFrom(item))
    assertEquals(PlaceChanges(wish = WishEdit.Remove(round)), untouched(item).copy(wishlist = false).changesFrom(item))
  }

  @Test
  fun `行ったは直した優先度を持ち_訪問済みの印は一緒に渡さない`() {
    val item = item(wishlistId = round, priority = Priority.HIGH)
    val visit = WishVisit.Unrecorded(null)
    val edits = untouched(item).copy(wishlist = false, priority = Priority.LOW, visited = true, wishVisit = visit)

    assertEquals(PlaceChanges(wish = WishEdit.Fulfill(round, Priority.LOW, visit)), edits.changesFrom(item))
  }

  @Test
  fun `立ち寄りのある場所の訪問済みは変えたことにしない`() {
    val item = item(visitCount = 2)

    assertEquals(PlaceChanges(), untouched(item).copy(visited = false).changesFrom(item))
  }
}
