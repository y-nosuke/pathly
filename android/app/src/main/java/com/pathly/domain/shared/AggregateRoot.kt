package com.pathly.domain.shared

/**
 * 集約ルートの土台。操作の中で起きたことを [record] で溜め、[UnitOfWork] が保存のときに [pullEvents] で取り出す。
 *
 * 集約は相手の集約を id でしか持たない。読み書きは [AggregateRepository] を [UnitOfWorkScope] を通して行う。
 *
 * @param ID 集約の id の型（[PlaceId] など）。
 */
abstract class AggregateRoot<ID : Any> {

  /** 集約の id。まだ保存していない新しい集約は null（保存すると [AggregateRepository.save] が id を返す）。 */
  abstract val id: ID?

  private val pendingEvents = mutableListOf<DomainEvent>()

  /** 操作の中で起きたことを溜める（集約のメソッドから呼ぶ）。 */
  protected fun record(event: DomainEvent) {
    pendingEvents += event
  }

  /**
   * 溜めたイベントを取り出して空にする。**[UnitOfWork] だけが呼ぶ**（ほかで取り出すと、ポリシーに渡らず決まりが破れる）。
   */
  fun pullEvents(): List<DomainEvent> {
    val events = pendingEvents.toList()
    pendingEvents.clear()
    return events
  }
}
