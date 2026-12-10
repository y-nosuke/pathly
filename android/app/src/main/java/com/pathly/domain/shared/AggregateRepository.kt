package com.pathly.domain.shared

/**
 * 集約の Repository（書き込み用。集約を丸ごと読む・保存する・消すだけ）。interface は domain、実装は data。
 *
 * どのメソッドも [UnitOfWork.Access] を取る。これは [UnitOfWork] の中でしか作れないので、
 * **[UnitOfWorkScope] を通さずに読み書きするとコンパイルが通らない**（保存だけしてイベントを落とす書き方を作れなくする）。
 * 画面の読み出しはここを通さず、クエリ（`domain/query`）を使う。
 */
interface AggregateRepository<ID : Any, A : AggregateRoot<ID>> {

  /** [id] の集約を丸ごと読む。無ければ null。 */
  suspend fun load(id: ID, access: UnitOfWork.Access): A?

  /**
   * [aggregate] を丸ごと書き、その id を返す。
   *
   * - id が null（新しい集約）なら入れて、振った id を返す。保存した後で続けて直すときは、返った id で読み直す。
   * - id があれば丸ごと書き直す。**その id の行が無ければ同じ id で入れ直す**（取り消しで消した集約を戻すため）。
   */
  suspend fun save(aggregate: A, access: UnitOfWork.Access): ID

  /** [id] の集約を消す（集約の中の行も）。[UnitOfWork] がポリシーを回し終えた後・コミットの前に呼ぶ。 */
  suspend fun delete(id: ID, access: UnitOfWork.Access)
}
