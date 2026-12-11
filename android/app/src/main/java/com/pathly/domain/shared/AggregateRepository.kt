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
   * [ids] の集約をまとめて読む（無い id は飛ばす。順番は問わない）。多くの集約を読むポリシー（行きたいの見直しなど）のため。
   * 既定は 1 つずつ [load] する。問い合わせの回数を集約の数に比例させたくない実装は、まとめて読むように上書きする。
   */
  suspend fun loadAll(ids: Collection<ID>, access: UnitOfWork.Access): List<A> = ids.mapNotNull { load(it, access) }

  /**
   * [aggregate] の写しを作る。後で [aggregate] を直しても変わらない、別の物にする（行の id も含めて同じ姿）。
   * [UnitOfWork] が、読んだときの姿（＝ DB の今の姿）を控えるのに使う。DB を読み直さずに済ませるため。
   */
  fun copyOf(aggregate: A): A

  /**
   * [aggregate] を丸ごと書き、その id を返す。
   *
   * - id が null（新しい集約）なら入れて、振った id を返す。保存した後で続けて直すときは、返った id で読み直す。
   * - id があれば丸ごと書き直す。**その id の行が無ければ同じ id で入れ直す**（取り消しで消した集約を戻すため）。
   *
   * [stored] は DB の今の姿（行が無ければ null）。[UnitOfWork] が読んだときの写しか、読み直した姿を渡す。
   * 実装は [stored] と比べて変わった行だけ書けばよく、**DB を読み直さない**。
   */
  suspend fun save(aggregate: A, stored: A?, access: UnitOfWork.Access): ID

  /** [id] の集約を消す（集約の中の行も）。[UnitOfWork] がポリシーを回し終えた後・コミットの前に呼ぶ。 */
  suspend fun delete(id: ID, access: UnitOfWork.Access)
}
