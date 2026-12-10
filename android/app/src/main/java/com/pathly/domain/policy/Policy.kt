package com.pathly.domain.policy

import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.UnitOfWorkScope

/**
 * ポリシー（集約をまたぐ決まり → docs/designs/domain-model.md の「ポリシー」）。
 *
 * イベントを受け、同じトランザクションの中で別の集約を読んで直す。**判断は受け手の集約のメソッドに置き、ポリシーは事実を集めて渡すだけ**にする。
 * Hilt の `@IntoSet` で登録する（`di/UnitOfWorkModule`）。
 *
 * - **ほかのポリシーとの順番に頼らない**。Hilt の集合は順番を保証しない。判断は「今の事実」（今読んだ集約）で行い、どの順で動いても同じ結果にする。
 * - **ネットワークを呼ばない**（トランザクションを持ったまま待つと、ほかの書き込みが全部止まる）。後で処理するものはアウトボックスへ（#369）。
 * - **輪を作らない**。出したイベントがまた自分を呼ぶ流れは、[com.pathly.domain.shared.UnitOfWork] の回す回数の上限で例外になる。
 */
interface Policy {

  /** [event] を受け持つか。 */
  fun handles(event: DomainEvent): Boolean

  /** [event] を受けて集約を直す。読み書きは [scope] を通す（直した集約は取り消しの控えにも入る）。 */
  suspend fun on(event: DomainEvent, scope: UnitOfWorkScope)
}
