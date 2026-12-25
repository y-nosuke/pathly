package com.pathly.presentation.places

import androidx.compose.runtime.saveable.SaverScope
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.query.PlaceListItem
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.WishHistoryEntry
import com.pathly.domain.usecase.WishVisit
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所の編集の下書きと保存の段階（→ adr/0066・docs/specs/places.md の「編集して保存する」）。
 *
 * 保存を押してから保存した値が DB から戻るまで、押したときの値を見せ続けること（一瞬でも古い姿に戻らない）、
 * 失敗したら下書きが残ること、触っていない項目はほかの画面で直された値を追いかけることを見る。
 */
class PlaceEditorStateTest {

  private val state = PlaceEditorState(initiallyOpenLinkPicker = false)

  // 保存を受けたが、まだ結果を返していない（書いている最中）。
  private var pendingDone: ((PlaceSaveOutcome) -> Unit)? = null
  private var savedEdits: PlaceEdits? = null
  private val onSave: PlaceSaveAction = { edits, onDone ->
    savedEdits = edits
    pendingDone = onDone
  }

  private fun finishSave(outcome: PlaceSaveOutcome) = requireNotNull(pendingDone).invoke(outcome)

  @Test
  fun `記録なしで行ったを保存すると_書いている間も戻る前も戻った後も行きたいは付かない`() {
    val wished = item(wishlistId = uuid(10), priority = Priority.HIGH)
    state.setWishVisit(wished, WishVisit.Unrecorded(LocalDate.of(2026, 12, 1)))
    assertFalse(state.wishlist(wished))

    state.save(wished, onSave)
    // 書いている間。
    assertTrue(state.isSaving)
    assertFalse(state.wishlist(wished))
    assertTrue(state.visited(wished))

    finishSave(PlaceSaveOutcome.Saved)
    // 書き終えたが、購読している場所はまだ前の姿（行きたいが付いている）。
    assertFalse(state.isSaving)
    state.settle(wished)
    assertFalse(state.wishlist(wished))
    assertTrue(state.visited(wished))
    assertFalse(state.hasChanges(wished))

    // 保存した値が戻ってきた。
    val fulfilled = wished.copy(wishlistId = null, priority = null, markedVisitedAt = Date(0), fulfilledWishCount = 1)
    state.settle(fulfilled)
    assertFalse(state.wishlist(fulfilled))
    assertTrue(state.visited(fulfilled))
    assertNull(state.wishVisit(fulfilled))
    assertFalse(state.hasChanges(fulfilled))
  }

  @Test
  fun `行きたいを付けて保存すると_戻る前の古い姿でも外れた姿にならない`() {
    val plain = item()
    state.setWishlist(plain, true)
    state.setPriority(plain, Priority.HIGH)

    state.save(plain, onSave)
    assertTrue(state.wishlist(plain))
    finishSave(PlaceSaveOutcome.Saved)
    state.settle(plain)
    assertTrue(state.wishlist(plain))
    assertEquals(Priority.HIGH, state.priority(plain))

    val wished = plain.copy(wishlistId = uuid(20), priority = Priority.HIGH)
    state.settle(wished)
    assertTrue(state.wishlist(wished))
    assertEquals(Priority.HIGH, state.priority(wished))
    assertFalse(state.hasChanges(wished))

    // 戻った後に行きたいがほかで外れても、前に溜めた行きたいが当てはまり直さない。
    val removed = plain.copy(markedVisitedAt = null)
    assertFalse(state.wishlist(removed))
    assertFalse(state.hasChanges(removed))
  }

  @Test
  fun `保存が失敗したら_溜めた変更が残り_もう一度保存できる`() {
    val wished = item(wishlistId = uuid(10), priority = Priority.MEDIUM)
    val link = PlaceSearchResult("g-1", "珈琲みなと", null, null, 35.0, 139.0)
    state.setNote("窓際の席")
    state.setWishVisit(wished, WishVisit.Unrecorded(null))
    state.pendingLink = link

    state.save(wished, onSave)
    finishSave(PlaceSaveOutcome.Failed)

    assertFalse(state.isSaving)
    assertEquals("窓際の席", state.note(wished))
    assertNotNull(state.wishVisit(wished))
    assertEquals(link, state.pendingLink)
    assertTrue(state.hasChanges(wished))

    var done: Boolean? = null
    state.save(wished, onSave) { done = it }
    finishSave(PlaceSaveOutcome.Saved)
    assertEquals(true, done)
    assertEquals(link, savedEdits?.link)
  }

  @Test
  fun `書いている間は編集を受け付けず_保存を押してもう一度書かない`() {
    val plain = item()
    state.setName("新しい名前")
    state.save(plain, onSave)
    val first = pendingDone

    state.setNote("書いている間のメモ")
    state.save(plain, onSave)

    assertEquals(first, pendingDone)
    assertEquals("", state.note(plain))
    assertFalse(state.hasChanges(plain))
  }

  @Test
  fun `触っていない項目は_ほかの画面で直された値を追いかけ_保存でも古い値を渡さない`() {
    val before = item(note = "前のメモ")
    state.setName("新しい名前")

    // ほかの画面で同じ場所のメモを直して戻った。
    val changedElsewhere = before.copy(place = before.place.copy(note = "ほかで直したメモ"))
    assertEquals("ほかで直したメモ", state.note(changedElsewhere))
    assertEquals("新しい名前", state.name(changedElsewhere))

    state.save(changedElsewhere, onSave)
    assertEquals("ほかで直したメモ", savedEdits?.note)
    assertEquals("新しい名前", savedEdits?.name)
  }

  @Test
  fun `触った項目は_ほかの画面で直されても下書きの値を見せる`() {
    val before = item(note = "前のメモ")
    state.setNote("こちらのメモ")

    val changedElsewhere = before.copy(place = before.place.copy(note = "ほかで直したメモ"))
    assertEquals("こちらのメモ", state.note(changedElsewhere))
    assertTrue(state.hasChanges(changedElsewhere))
  }

  @Test
  fun `戻りを待つ間に保存した値が入らないまま場所が変わったら_待つのをやめて保存済みの値を見せる`() {
    val plain = item()
    state.setNote("こちらのメモ")
    state.save(plain, onSave)
    finishSave(PlaceSaveOutcome.Saved)
    state.settle(plain)
    assertEquals("こちらのメモ", state.note(plain))

    // 同じ時にほかで別のメモに直された。
    val other = plain.copy(place = plain.place.copy(note = "ほかで直したメモ"))
    state.settle(other)
    assertEquals("ほかで直したメモ", state.note(other))
  }

  @Test
  fun `戻りを待つ間に編集できない項目だけが変わっても_押したときの値を見せ続ける`() {
    val wished = item(wishlistId = uuid(10), priority = Priority.HIGH)
    state.setWishVisit(wished, WishVisit.Unrecorded(null))
    state.save(wished, onSave)
    finishSave(PlaceSaveOutcome.Saved)
    state.settle(wished)

    // 記録中に立ち寄りの時刻だけが変わった（保存した値はまだ戻っていない）。
    val touched = wished.copy(lastStopAt = Date(5))
    state.settle(touched)

    assertFalse(state.wishlist(touched))
  }

  @Test
  fun `戻りを待つ間に編集を始めたら_保存済みの値から編集する`() {
    val plain = item()
    state.setNote("こちらのメモ")
    state.save(plain, onSave)
    finishSave(PlaceSaveOutcome.Saved)

    state.setName("続けて直した名前")

    assertEquals("続けて直した名前", state.name(plain))
    // 戻る前の値（DB の今の姿）を見せる。メモは保存に入ったので、下書きには無い。
    assertEquals("", state.note(plain))
  }

  @Test
  fun `選んだ施設は_ほかの画面へ進んで戻っても残る`() {
    val links = listOf(
      PlaceSearchResult("g-1", "珈琲みなと", "神奈川県", PlaceCategory("cafe", "カフェ"), 35.0, 139.0),
      PlaceSearchResult("g-2", null, null, null, 35.0, 139.0),
    )
    links.forEach { link ->
      state.pendingLink = link
      val saved = with(PlaceEditorState.Saver) { SaverScope { true }.save(state) }!!

      assertEquals(link, PlaceEditorState.Saver.restore(saved)!!.pendingLink)
    }
  }

  @Test
  fun `施設の紐付けが断られたら_相手が出たところで確認を出す合図を立てる`() {
    val plain = item()
    state.pendingLink = PlaceSearchResult("g-1", "珈琲みなと", null, null, 35.0, 139.0)
    state.save(plain, onSave)
    finishSave(PlaceSaveOutcome.LinkRefused)

    assertTrue(state.awaitingLinkResult)
    assertNull(state.pendingLink)
  }

  @Test
  fun `行きたいに戻すのを保存して改めて行ったになったら_行きたいの姿を見せ続けない`() {
    val fulfilled = item()
    state.setUndoFulfillment(
      fulfilled,
      WishHistoryEntry(uuid(20), WishFulfillmentSource.UNRECORDED, null, null, null, null, wishedAt = Date(0), priority = Priority.HIGH),
    )
    assertTrue(state.wishlist(fulfilled))

    state.save(fulfilled, onSave)
    finishSave(PlaceSaveOutcome.FulfilledAgain)
    // 場所の値は前と同じ（行きたいでない）ままなので、変わるのを待たない。
    state.settle(fulfilled)

    assertFalse(state.wishlist(fulfilled))
    assertNull(state.undoFulfillment(fulfilled))
    assertFalse(state.hasChanges(fulfilled))
  }

  private fun item(
    note: String? = null,
    wishlistId: Uuid? = null,
    priority: Priority? = null,
  ) = PlaceListItem(
    place = PlaceView(
      id = uuid(1),
      name = null,
      latitude = 35.0,
      longitude = 139.0,
      note = note,
      googleName = "喫茶ひなた",
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    ),
    wishlistId = wishlistId,
    priority = priority,
    markedVisitedAt = null,
    visitCount = 0,
  )
}
