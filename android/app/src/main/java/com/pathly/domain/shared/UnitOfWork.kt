package com.pathly.domain.shared

import com.pathly.domain.policy.Policy
import com.pathly.domain.repository.TransactionRunner
import com.pathly.util.Logger
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 書き込みの単位（→ adr/0067・docs/designs/domain-model.md の「書き込みの流れ」）。
 * 1 つのロック（[WriteLock]）と 1 つのトランザクション（[TransactionRunner]）を 1 組にし、その中で次の順に行う。
 *
 * 1. ロックを取る（外側）
 * 2. トランザクションを始める（内側。ここから下が [WhileHoldingLock]）
 * 3. ブロック（アプリケーションサービスが集約を読む → メソッドを呼ぶ → [UnitOfWorkScope.save]）
 * 4. 溜まったイベントを先入れ先出しでポリシーに渡す。ポリシーが出したイベントも、新しいイベントが無くなるまで回す
 * 5. 登録された削除（[UnitOfWorkScope.delete]）を行う
 * 6. 後で処理するイベント（[UnitOfWorkScope.defer]）をアウトボックスに書き、済んだもの（[UnitOfWorkScope.completeDeferred]）を消す
 * 7. コミット → 積んだものがあれば処理を予約（[Outbox.schedule]）→ [UnitOfWorkScope.afterCommit]（失敗したら 3〜6 を全部戻し → [UnitOfWorkScope.afterRollback]）
 * 8. ロックを放す
 *
 * 決まり:
 * - **ロックは再入できない**。ブロックやポリシーの中から、別のアプリケーションサービスや、ロックを取る今の Repository のメソッドを呼ばない。
 * - **ブロックやポリシーの中でネットワークを呼ばない**。トランザクションを持ったまま待つと、記録サービスの点の保存まで止まる。
 *   要るものは Unit of Work に入る前に引いておく。後で処理するものはアウトボックスへ（[UnitOfWorkScope.defer]）。
 * - **集約の表に書くのは Unit of Work を通る道だけ**。ロックの外で同じ表を列ごとに書くと、集約の丸ごとの保存で消える。
 * - 取り消しの控えは最新の 1 件だけ持つ（[runUndoable]・[undo]）。
 */
@Singleton
class UnitOfWork @Inject constructor(
  private val lock: WriteLock,
  private val transactions: TransactionRunner,
  private val policies: Set<@JvmSuppressWildcards Policy>,
  private val outbox: Outbox,
) {

  /**
   * [AggregateRepository] を呼ぶための印。**[UnitOfWork] の中でしか作れない**ので、[UnitOfWorkScope] を通さずに
   * 集約の Repository を呼ぶとコンパイルが通らない。
   *
   * Kotlin の `private constructor` は外側のクラスからも呼べないため、`sealed`（同じパッケージの中でしか継ぎ足せない）にして、
   * 唯一の実体を [UnitOfWork] の `private` な [Granted] に置く。テストのために作る道も作らない。
   */
  sealed class Access

  private object Granted : Access()

  /** 控えを取った最新の書き込み（[lock] の下でだけ触る）。 */
  private var lastUndo: UndoRecord? = null
  private var nextUndoToken = 1L

  /** ロックを取り、[block] を 1 つのトランザクションで行う（上の 1〜8）。[block] の戻り値を返す。 */
  suspend fun <T> run(block: suspend UnitOfWorkScope.() -> T): T = lock.withLock { inner.run(block) }

  /**
   * [run] と同じことをして、書いた集約の前の姿を取り消しの控えにする（前の控えは捨てる）。
   * 何も書かなかった（書いた集約も [UnitOfWorkScope.onUndo] も無い）ときは、前の控えを残し、何も戻さない番号を返す。
   */
  suspend fun <T> runUndoable(block: suspend UnitOfWorkScope.() -> T): Undoable<T> = lock.withLock { inner.runUndoable(block) }

  /**
   * [token] の控えを戻す。控えの集約を前の姿で保存し直し（新しく作った集約は消し）、[UnitOfWorkScope.onUndo] の手順を行う。
   * **ポリシーは走らせない**（控えには触った集約が全部入っているので、まとめて戻せば操作の前の姿になる）。
   * もっと新しい控えがある・控えの集約を別の書き込みが直した後なら、何もせず false。
   *
   * 戻せなかったとき（控えを取った後の書き込みが、控えの中の新しい集約を指していて、消すと外部キーの違反になる など）は、
   * 何も戻さずに控えを捨てて false（画面は「戻せなかった」と出す）。
   *
   * 控えを捨てる判断は Unit of Work を通る書き込みしか見ない。**移している間は、今の道（Unit of Work を通らない Repository）でも書く集約を、
   * 控えを取る操作で書かない**（今の道で書いた新しい変更を、取り消しが前の姿で上書きして消してしまう）。
   */
  suspend fun undo(token: UndoToken): Boolean = lock.withLock { inner.undo(token) }

  private val inner = WhileHoldingLock()

  /** トランザクションから先（上の 2〜7）。ロックは呼び出し側が持っている前提。 */
  private inner class WhileHoldingLock {

    suspend fun <T> run(block: suspend UnitOfWorkScope.() -> T): T = execute(undoable = false, block).first

    suspend fun <T> runUndoable(block: suspend UnitOfWorkScope.() -> T): Undoable<T> {
      val (result, token) = execute(undoable = true, block)
      return Undoable(result, checkNotNull(token))
    }

    suspend fun undo(token: UndoToken): Boolean {
      val record = lastUndo?.takeIf { it.token == token } ?: return false
      lastUndo = null
      try {
        transactions.run {
          for (touched in record.touched.asReversed()) touched.restore()
          for (step in record.undoSteps.asReversed()) step()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logger.w("取り消しを戻せなかった（控えは捨てた）", e)
        return false
      }
      runHooks(record.afterUndoActions.asReversed(), "取り消しの後")
      return true
    }
  }

  private suspend fun <T> execute(undoable: Boolean, block: suspend UnitOfWorkScope.() -> T): Pair<T, UndoToken?> {
    val scope = Scope()
    val result = try {
      transactions.run {
        val value = scope.block()
        scope.dispatchEvents()
        scope.flushDeletes()
        scope.flushOutbox()
        value
      }
    } catch (e: Throwable) {
      scope.close()
      runHooks(scope.afterRollbackActions, "ロールバックの後")
      throw e
    }
    scope.close()
    val token = keepUndo(scope, undoable)
    if (scope.hasDeferred) runHooks(listOf { outbox.schedule() }, "アウトボックスの予約")
    runHooks(scope.afterCommitActions, "コミットの後")
    return result to token
  }

  /** 控えを取る書き込みなら控えを置き換える。取らない書き込みが控えの集約を直したら、控えを捨てる（戻すと新しい変更を消すため）。 */
  private fun keepUndo(scope: Scope, undoable: Boolean): UndoToken? {
    if (undoable) {
      val token = UndoToken(nextUndoToken++)
      // 何も書かなかったなら、前の控えを残す（その番号では何も戻らない）。
      if (scope.touched.isNotEmpty() || scope.undoSteps.isNotEmpty()) {
        lastUndo = UndoRecord(token, scope.touched.values.toList(), scope.undoSteps.toList(), scope.afterUndoActions.toList())
      }
      return token
    }
    val last = lastUndo
    if (last != null && last.touched.any { it.key in scope.touched }) lastUndo = null
    return null
  }

  private suspend fun runHooks(actions: List<suspend () -> Unit>, timing: String) {
    for (action in actions) {
      try {
        action()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // 書き込みはもう確定（または戻し済み）なので、ここでの失敗で結果を変えない。
        logger.e("${timing}の処理に失敗", e)
      }
    }
  }

  private data class Key(val repository: AggregateRepository<*, *>, val id: Any)

  /** 書いた集約の前の姿と、それを戻す手順。 */
  private class Touched(val key: Key, val restore: suspend () -> Unit)

  private class UndoRecord(
    val token: UndoToken,
    val touched: List<Touched>,
    val undoSteps: List<suspend () -> Unit>,
    val afterUndoActions: List<suspend () -> Unit>,
  )

  private inner class Scope : UnitOfWorkScope {
    private var open = true
    private val events = ArrayDeque<DomainEvent>()
    private val pendingDeletes = mutableListOf<suspend () -> Unit>()

    /** 書いた順（取り消しは逆順に戻す）。 */
    val touched = LinkedHashMap<Key, Touched>()

    /**
     * DB の今の姿が分かっている集約（読んだときの写し。値が null なら行が無い）。保存すると外す（保存で振られた行の id を知らないため）。
     * 保存・削除のときにここにあれば、DB を読み直さない。
     */
    private val stored = HashMap<Key, Any?>()
    val undoSteps = mutableListOf<suspend () -> Unit>()
    val afterCommitActions = mutableListOf<suspend () -> Unit>()
    val afterRollbackActions = mutableListOf<suspend () -> Unit>()
    val afterUndoActions = mutableListOf<suspend () -> Unit>()

    override suspend fun <ID : Any, A : AggregateRoot<ID>> load(repository: AggregateRepository<ID, A>, id: ID): A? {
      checkOpen()
      val aggregate = repository.load(id, Granted)
      stored[Key(repository, id)] = aggregate?.let(repository::copyOf)
      return aggregate
    }

    override suspend fun <ID : Any, A : AggregateRoot<ID>> loadAll(repository: AggregateRepository<ID, A>, ids: Collection<ID>): List<A> {
      checkOpen()
      if (ids.isEmpty()) return emptyList()
      val aggregates = repository.loadAll(ids, Granted)
      val found = aggregates.associateBy { checkNotNull(it.id) { "読んだ集約に id が無い" } }
      for (id in ids) stored[Key(repository, id)] = found[id]?.let(repository::copyOf)
      return aggregates
    }

    /** この Unit of Work で振った id（Repository ごと）。振っただけでまだ保存していない id とも重ならないように渡す。 */
    private val issuedIds = HashMap<AggregateRepository<*, *>, MutableSet<Any>>()

    override suspend fun <ID : Any, A : AggregateRoot<ID>> newId(repository: IdIssuingRepository<ID, A>): ID {
      checkOpen()
      @Suppress("UNCHECKED_CAST")
      val issued = issuedIds.getOrPut(repository) { mutableSetOf() } as MutableSet<ID>
      val id = repository.nextId(issued.toSet(), Granted)
      check(issued.add(id)) { "同じ id をもう振った: $id" }
      // まだ行が無いと分かっているので、保存のときに DB を読み直さない。
      stored[Key(repository, id)] = null
      return id
    }

    override suspend fun <ID : Any, A : AggregateRoot<ID>> save(repository: AggregateRepository<ID, A>, aggregate: A): ID {
      checkOpen()
      val current = aggregate.id?.let { storedImage(repository, it) }
      aggregate.id?.let { rememberBeforeImage(repository, it, current) }
      val id = repository.save(aggregate, current, Granted)
      // 新しく作った集約は、前の姿が無い（取り消しでは消す）。
      val key = Key(repository, id)
      stored.remove(key)
      if (key !in touched) touched[key] = Touched(key) { repository.delete(id, Granted) }
      events.addAll(aggregate.pullEvents())
      return id
    }

    override suspend fun <ID : Any, A : AggregateRoot<ID>> delete(repository: AggregateRepository<ID, A>, aggregate: A) {
      checkOpen()
      val id = requireNotNull(aggregate.id) { "保存していない集約は消せない" }
      rememberBeforeImage(repository, id, storedImage(repository, id))
      pendingDeletes += { repository.delete(id, Granted) }
      events.addAll(aggregate.pullEvents())
    }

    /** 積んだ・済んだ後で処理するイベント（同じものは 1 つ）。 */
    private val deferred = LinkedHashSet<DeferredEvent>()
    private val completed = LinkedHashSet<DeferredEvent>()
    val hasDeferred: Boolean get() = deferred.isNotEmpty()

    override fun defer(event: DeferredEvent) {
      checkOpen()
      deferred += event
    }

    override fun completeDeferred(event: DeferredEvent) {
      checkOpen()
      completed += event
    }

    override fun onUndo(step: suspend () -> Unit) {
      checkOpen()
      undoSteps += step
    }

    override fun afterCommit(action: suspend () -> Unit) {
      checkOpen()
      afterCommitActions += action
    }

    override fun afterRollback(action: suspend () -> Unit) {
      checkOpen()
      afterRollbackActions += action
    }

    override fun afterUndo(action: suspend () -> Unit) {
      checkOpen()
      afterUndoActions += action
    }

    /** DB の今の姿。読んだときの写しがあればそれ、無ければ（読まずに書く・保存した後にまた書く）DB から読む。 */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <ID : Any, A : AggregateRoot<ID>> storedImage(repository: AggregateRepository<ID, A>, id: ID): A? {
      val key = Key(repository, id)
      if (key in stored) return stored[key] as A?
      return repository.load(id, Granted)
    }

    /**
     * この書き込みで初めて書く集約なら、書く前の姿（[current]。DB の今の姿）を控える。[current] は誰も直さない写しなので、そのまま持つ。
     * 集約をまたいで DB が書き換える外部キーは置かない（確認を遅らせた外部キーにする → #363 の計画）ので、
     * 初めて書く時点の DB の姿が、この操作の前の姿になる。
     */
    private fun <ID : Any, A : AggregateRoot<ID>> rememberBeforeImage(repository: AggregateRepository<ID, A>, id: ID, current: A?) {
      val key = Key(repository, id)
      if (key in touched) return
      touched[key] = Touched(key) {
        if (current == null) {
          repository.delete(id, Granted)
        } else {
          repository.save(current, repository.load(id, Granted), Granted)
        }
      }
    }

    /** 溜まったイベントを先入れ先出しでポリシーに渡す。ポリシーが出したイベントも、無くなるまで回す。 */
    suspend fun dispatchEvents() {
      var dispatched = 0
      while (events.isNotEmpty()) {
        check(++dispatched <= MAX_EVENTS) { "イベントが $MAX_EVENTS 件を超えた。ポリシーが輪になっていないか" }
        val event = events.removeFirst()
        for (policy in policies) {
          if (policy.handles(event)) policy.on(event, this)
        }
      }
    }

    suspend fun flushDeletes() {
      for (delete in pendingDeletes) delete()
      pendingDeletes.clear()
    }

    /** 済んだものを消してから、積んだものを書く（同じ書き込みで済ませて積み直したものは残す）。 */
    suspend fun flushOutbox() {
      if (completed.isNotEmpty()) outbox.complete(completed)
      if (deferred.isNotEmpty()) outbox.add(deferred)
    }

    fun close() {
      open = false
    }

    private fun checkOpen() = check(open) { "Unit of Work を抜けた後に使った" }
  }

  private companion object {
    /** 1 回の書き込みでポリシーに渡すイベントの上限（輪になったときの保険。超えたら全部戻す）。 */
    const val MAX_EVENTS = 1000

    val logger = Logger("UnitOfWork")
  }
}
