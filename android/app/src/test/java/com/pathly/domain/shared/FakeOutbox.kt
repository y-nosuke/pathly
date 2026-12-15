package com.pathly.domain.shared

/** ユニットテスト用の [Outbox]。書いたイベントをメモリに持ち、予約した回数を数える（トランザクションは見ない）。 */
class FakeOutbox : Outbox {
  /** まだ済んでいないイベント（書いた順）。 */
  val pending = LinkedHashSet<DeferredEvent>()
  var scheduled = 0
    private set

  override suspend fun add(events: Collection<DeferredEvent>) {
    pending += events
  }

  override suspend fun complete(events: Collection<DeferredEvent>) {
    pending -= events.toSet()
  }

  override fun schedule() {
    scheduled++
  }
}
