package com.pathly.presentation.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 経路詳細を戻るときの段階（→ docs/specs/screens.md の「保存」・adr/0080・adr/0066）。
 * 保存していない変更があれば聞き、聞いて保存なら書き終えてから戻る。書いている間の戻るは受け流す。
 */
class TrackDetailLeaveTest {

  private val state = TrackDetailScreenState()

  private var saves = 0
  private var discards = 0
  private var pendingDone: ((Boolean) -> Unit)? = null
  private fun edit(hasChanges: Boolean = true, isSaving: Boolean = false) = TrackEditUi(
    hasChanges = hasChanges,
    isSaving = isSaving,
    onSave = { onDone ->
      saves++
      pendingDone = onDone
    },
    onDiscard = { discards++ },
  )

  private var backs = 0
  private val onBack: () -> Unit = { backs++ }

  @Test
  fun `保存していない変更が無ければ_そのまま戻る`() {
    state.requestBack(edit(hasChanges = false), onBack)

    assertEquals(1, backs)
    assertFalse(state.askingLeave)
  }

  @Test
  fun `保存していない変更があれば_戻らずに聞く`() {
    state.requestBack(edit(), onBack)

    assertEquals(0, backs)
    assertTrue(state.askingLeave)
  }

  @Test
  fun `書いている間の戻るは_聞かずに受け流す`() {
    state.requestBack(edit(isSaving = true), onBack)

    assertEquals(0, backs)
    assertFalse(state.askingLeave)
  }

  @Test
  fun `聞いて保存なら_書き終えてから戻り_書いている間の戻るは受け流す`() {
    state.requestBack(edit(), onBack)

    state.saveAndLeave(edit(), onBack)
    assertFalse(state.askingLeave)
    assertEquals(1, saves)
    // 書いている間の戻るは、聞き直さず・先に抜けない。
    state.requestBack(edit(), onBack)
    assertFalse(state.askingLeave)
    assertEquals(0, backs)

    requireNotNull(pendingDone).invoke(true)
    assertEquals(1, backs)
    assertFalse(state.savingToLeave)
  }

  @Test
  fun `聞いて保存で書けなかったら_画面に残る`() {
    state.saveAndLeave(edit(), onBack)
    requireNotNull(pendingDone).invoke(false)

    assertEquals(0, backs)
    assertFalse(state.savingToLeave)
    assertEquals(0, discards)
  }

  @Test
  fun `聞いて捨てるなら_下書きを捨てて戻る`() {
    state.requestBack(edit(), onBack)

    state.discardAndLeave(edit(), onBack)

    assertEquals(1, backs)
    assertEquals(1, discards)
    assertFalse(state.askingLeave)
  }
}
