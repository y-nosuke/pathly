package com.pathly.domain.shared

/**
 * [UnitOfWork] の中で集約を読み書きする口。アプリケーションサービスは `unitOfWork.run { ... }` のブロックで、
 * ポリシーは [com.pathly.domain.policy.Policy.on] の引数で受け取る。
 *
 * 集約の Repository はここを通してしか呼べない（[UnitOfWork.Access] が要る）。ここを通すと、次が漏れなく行われる:
 * - 保存・削除のときに集約のイベントを取り出し、ポリシーに渡す。
 * - 書く集約の、書く前の姿を取り消しの控えに入れる（ポリシーの中で書いた分も）。
 *
 * [UnitOfWork] を抜けた後に使うと例外になる。
 */
interface UnitOfWorkScope {

  /** [id] の集約を読む。無ければ null。 */
  suspend fun <ID : Any, A : AggregateRoot<ID>> load(repository: AggregateRepository<ID, A>, id: ID): A?

  /** [ids] の集約をまとめて読む（無い id は飛ばす → [AggregateRepository.loadAll]）。 */
  suspend fun <ID : Any, A : AggregateRoot<ID>> loadAll(repository: AggregateRepository<ID, A>, ids: Collection<ID>): List<A>

  /**
   * 新しい集約の id を、保存の前に振る（→ [IdIssuingRepository]・adr/0073）。同じ Unit of Work で何度呼んでも重ならない。
   * 振った id で作った集約は、まだ行が無いものとして保存する（DB を読み直さない）。
   */
  suspend fun <ID : Any, A : AggregateRoot<ID>> newId(repository: IdIssuingRepository<ID, A>): ID

  /**
   * [aggregate] を保存し、溜まったイベントをポリシーへ回す列に入れる。保存した集約の id を返す。
   * 新しい集約（id が null）を保存した後で続けて直すときは、返った id で読み直す。
   */
  suspend fun <ID : Any, A : AggregateRoot<ID>> save(repository: AggregateRepository<ID, A>, aggregate: A): ID

  /**
   * [aggregate] を消すと登録し、溜まったイベント（`PlaceDeleted` など）をポリシーへ回す列に入れる。
   * **行を消すのはポリシーを回し終えた後・コミットの前**なので、ポリシーは消える集約とそれへの参照をまだ読める。
   * [aggregate] は保存済み（id がある）でなければならない。
   */
  suspend fun <ID : Any, A : AggregateRoot<ID>> delete(repository: AggregateRepository<ID, A>, aggregate: A)

  /**
   * 後で処理するイベントを積む（→ [DeferredEvent]）。登録された削除の後・コミットの前にアウトボックスに書き、コミットの後に処理を予約する。
   * 同じイベントを何度積んでも 1 つ。
   */
  fun defer(event: DeferredEvent)

  /** アウトボックスの [event] が済んだ（コミットと同じトランザクションで消す）。処理の結果を書くアプリケーションサービスが呼ぶ。 */
  fun completeDeferred(event: DeferredEvent)

  /**
   * 取り消しのときに、集約を戻すのと同じトランザクションで行う手順を足す。
   * ポリシーが集約の外に書き足した行（計画の版・状態の変化など）を消すために使う。控えを取る操作（[UnitOfWork.runUndoable]）でだけ使われる。
   */
  fun onUndo(step: suspend () -> Unit)

  /**
   * コミットの後に 1 回だけ行う（ロックはまだ持っている）。メモリの状態の差し替えなどに使う。
   * ここで失敗してもコミットは戻らない（ログに残す）。
   */
  fun afterCommit(action: suspend () -> Unit)

  /** ロールバックの後に 1 回だけ行う（ロックはまだ持っている）。メモリに先に置いた状態を捨てるのに使う。 */
  fun afterRollback(action: suspend () -> Unit)

  /**
   * この書き込みを取り消して、戻すトランザクションがコミットできた後に 1 回だけ行う（ロックはまだ持っている）。
   * [afterCommit] で書き換えたメモリの状態（記録中の場所など）を元に戻すのに使う。控えを取る操作（[UnitOfWork.runUndoable]）でだけ使われる。
   * ここで失敗しても取り消しは戻らない（ログに残す）。
   */
  fun afterUndo(action: suspend () -> Unit)
}
