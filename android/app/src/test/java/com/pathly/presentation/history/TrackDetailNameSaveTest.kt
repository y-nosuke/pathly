package com.pathly.presentation.history

import com.pathly.domain.query.TrackView
import com.pathly.testing.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/**
 * 経路詳細の名前の保存の段階（→ adr/0066・docs/specs/tracks.md の「名前を付ける場所」）。
 * 書いている間は二度書かず、書けなかったら決めた名前が残ることを見る。
 */
class TrackDetailNameSaveTest {

  private val state = TrackDetailScreenState()
  private val track = TrackView(id = uuid(1), startTime = Date(0), endTime = Date(1), isActive = false, name = "前の名前", createdAt = Date(0), updatedAt = Date(0))

  private val written = mutableListOf<String>()
  private var pendingDone: ((Boolean) -> Unit)? = null
  private val rename: (String, (Boolean) -> Unit) -> Unit = { name, onDone ->
    written += name
    pendingDone = onDone
  }

  @Test
  fun `書いている間は保存中で_もう一度押しても書かない`() {
    state.nameEdit = " 新しい名前 "

    state.saveName(track, rename)
    state.saveName(track, rename)

    assertTrue(state.isSavingName)
    assertEquals(listOf("新しい名前"), written)
    // 書いている間も、決めた名前を見出しに出し続ける。
    assertEquals("新しい名前", state.displayTrack(track).name)

    requireNotNull(pendingDone).invoke(true)
    assertFalse(state.isSavingName)
  }

  @Test
  fun `書けなかったら_決めた名前が残り_もう一度保存できる`() {
    state.nameEdit = "新しい名前"
    var result: Boolean? = null

    state.saveName(track, rename) { result = it }
    requireNotNull(pendingDone).invoke(false)

    assertEquals(false, result)
    assertFalse(state.isSavingName)
    assertTrue(state.hasNameChange(track))
    state.saveName(track, rename)
    assertEquals(2, written.size)
  }

  private var backs = 0
  private val onBack: () -> Unit = { backs++ }

  @Test
  fun `保存していない名前が無ければ_そのまま戻る`() {
    state.requestBack(track, onBack)

    assertEquals(1, backs)
    assertFalse(state.askingLeave)
  }

  @Test
  fun `保存していない名前があれば_戻らずに聞く`() {
    state.nameEdit = "新しい名前"

    state.requestBack(track, onBack)

    assertEquals(0, backs)
    assertTrue(state.askingLeave)
  }

  @Test
  fun `聞いて保存なら_書き終えてから戻り_書いている間の戻るは受け流す`() {
    state.nameEdit = "新しい名前"
    state.requestBack(track, onBack)

    state.saveAndLeave(track, rename, onBack)
    assertFalse(state.askingLeave)
    assertEquals(listOf("新しい名前"), written)
    // 書いている間の戻るは、聞き直さず・先に抜けない。
    state.requestBack(track, onBack)
    assertFalse(state.askingLeave)
    assertEquals(0, backs)

    requireNotNull(pendingDone).invoke(true)
    assertEquals(1, backs)
    assertFalse(state.savingToLeave)
  }

  @Test
  fun `聞いて保存で書けなかったら_画面に残る`() {
    state.nameEdit = "新しい名前"

    state.saveAndLeave(track, rename, onBack)
    requireNotNull(pendingDone).invoke(false)

    assertEquals(0, backs)
    assertFalse(state.savingToLeave)
    assertTrue(state.hasNameChange(track))
  }

  @Test
  fun `聞いて捨てるなら_決めた名前を捨てて戻る`() {
    state.nameEdit = "新しい名前"
    state.requestBack(track, onBack)

    state.discardAndLeave(onBack)

    assertEquals(1, backs)
    assertFalse(state.askingLeave)
    assertFalse(state.hasNameChange(track))
  }
}
