package com.pathly.domain.shared

/**
 * 後で処理するイベント（→ adr/0074・docs/designs/domain-model.md の「後で処理するイベント」）。ネットワークなど、Unit of Work の中で
 * 待てない処理の依頼。ポリシーが [UnitOfWorkScope.defer] で積み、Unit of Work がコミットと同じトランザクションで [Outbox] に書く。
 *
 * ポリシーに渡す [DomainEvent] とは別物（ポリシーは受けない。受けるのはアウトボックスのワーカー）。
 */
interface DeferredEvent

/**
 * アウトボックス（後で処理するイベントの置き場。実装は data の Room と WorkManager）。
 * 呼ぶのは [UnitOfWork] だけ（ポリシー・アプリケーションサービスは [UnitOfWorkScope.defer]・[UnitOfWorkScope.completeDeferred] を使う）。
 */
interface Outbox {

  /** [events] を書く（トランザクションの中）。同じイベントがもうある・対象がもう無いものは書かない。 */
  suspend fun add(events: Collection<DeferredEvent>)

  /** 済んだ [events] を消す（トランザクションの中）。 */
  suspend fun complete(events: Collection<DeferredEvent>)

  /** 処理を予約する（コミットの後）。もう予約してあれば何もしない。 */
  fun schedule()
}
