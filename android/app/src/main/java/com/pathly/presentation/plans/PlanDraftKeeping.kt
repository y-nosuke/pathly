package com.pathly.presentation.plans

import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 計画の詳細の書き込みの順番と、画面が見えなくなったときの下書き（→ docs/specs/plans.md の「保存と下書き」・adr/0080）。
 *
 * - 保存・下書き・下書きを捨てる・計画を消すを [inTurn] で一つずつ書く（隠れたときの下書きを書いている間に戻ってきて押しても、
 *   書き終えてから進むので、保存の後・捨てた後・消した計画に下書きが残らない）。
 * - 画面が隠れたら（[hidden]）、変えた中身を黙って下書きに残す。画面を離れると決めた後（[leave]）は残さない。
 *
 * 編集中の中身は [edit] で読むだけで、下書きを書いて状態に入れるのは [write]（ViewModel）を通す。
 */
internal class PlanDraftKeeping(
  private val scope: CoroutineScope,
  private val logger: Logger,
  private val edit: () -> PlanEditState?,
  private val write: suspend (PlanEditState) -> Unit,
  /** 隠れたときに残せなかった（画面が裏にある間は一言を受ける人がいないので、戻ったときに出す）。 */
  private val onHiddenWriteFailed: () -> Unit,
) {
  private val lock = Mutex()

  /** 画面を離れると決めた（戻るで捨てる・保存や下書きを済ませて戻る・消した）。閉じる途中で画面が隠れても、下書きに残さない。 */
  var leaving = false
    private set

  /**
   * 今ある下書きは、聞かずに残したもの（隠れたとき・戻るとき）。戻るときに「下書きに残しました［捨てる］」を出すかに使う
   * （隠れたときに残してから戻ってきて、そのまま戻っても出す）。「下書き」を押して残したら false。
   */
  var keptQuietly = false
    private set

  // 保存を書いている間に画面が隠れた（保存できなかったら、そのとき残せなかった中身を下書きに残す）。
  private var hiddenWhileSaving = false

  /** [block] を、ほかの書き込みと重ならないように一つずつ走らせる。 */
  suspend fun <T> inTurn(block: suspend () -> T): T = lock.withLock { block() }

  fun leave() {
    leaving = true
  }

  /**
   * 今の中身を下書きに書く（[shouldWrite] が順番が来たときの中身で書くかを決める）。書いたら true。
   * [quiet] は聞かずに残すとき（隠れた・戻る）。「下書き」を押して残すときは false。
   */
  suspend fun writeDraft(quiet: Boolean, shouldWrite: (PlanEditState) -> Boolean): Boolean = inTurn {
    val e = edit()
    if (e == null || e.isSaving || leaving || !shouldWrite(e)) return@inTurn false
    write(e)
    keptQuietly = quiet
    true
  }

  /** 画面が見えなくなった。最後に書いた中身（保存・下書き）から変わっていれば、黙って下書きに残す。保存中なら、保存できなかったときに残す。 */
  fun hidden() {
    if (leaving) return
    val e = edit() ?: return
    if (e.isSaving) {
      hiddenWhileSaving = true
      return
    }
    if (!e.hasUnsavedChanges) return
    scope.launch {
      try {
        writeDraft(quiet = true) { it.hasUnsavedChanges }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.e("Plan operation failed: hidden draft", e)
        onHiddenWriteFailed()
      }
    }
  }

  /** 保存を書き終えた（できてもできなくても）。その間に隠れていたら、ここで残す（保存できていれば変更は無いので書かない）。 */
  fun saveEnded() {
    if (!hiddenWhileSaving) return
    hiddenWhileSaving = false
    hidden()
  }
}
