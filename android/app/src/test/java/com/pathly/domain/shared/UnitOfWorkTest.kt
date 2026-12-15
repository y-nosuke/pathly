package com.pathly.domain.shared

import com.pathly.domain.policy.Policy
import com.pathly.domain.repository.TransactionRunner
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit of Work の流れ（→ docs/designs/domain-model.md の「書き込みの流れ」「取り消し」）。
 *
 * テスト用の集約（数を持つ [Counter] と、それを写す [Mirror]）とポリシーを、メモリの偽の DB で動かす。
 * 偽のトランザクションは、例外で抜けたら DB の中身を始めの姿に戻す（本物の Room での確かめは androidTest の `UnitOfWorkRoomTest`）。
 */
class UnitOfWorkTest {

  // ---- テスト用の DB・トランザクション・ロック ----

  private class FakeDb {
    val counters = mutableMapOf<Long, Int>()
    val mirrors = mutableMapOf<Long, Int>()
    val audit = mutableListOf<String>()
    var nextId = 100L
    var inTransaction = false

    fun copyState() = Triple(counters.toMap(), mirrors.toMap(), audit.toList())

    fun restore(state: Triple<Map<Long, Int>, Map<Long, Int>, List<String>>) {
      counters.clear()
      counters.putAll(state.first)
      mirrors.clear()
      mirrors.putAll(state.second)
      audit.clear()
      audit.addAll(state.third)
    }
  }

  private class FakeTransactionRunner(private val db: FakeDb) : TransactionRunner {
    override suspend fun <T> run(block: suspend () -> T): T {
      check(!db.inTransaction) { "トランザクションの入れ子はこのテストでは使わない" }
      val before = db.copyState()
      db.inTransaction = true
      try {
        return block()
      } catch (e: Throwable) {
        db.restore(before)
        throw e
      } finally {
        db.inTransaction = false
      }
    }
  }

  private class FakeWriteLock : WriteLock {
    var held = false
    var acquired = 0

    override suspend fun <T> withLock(block: suspend () -> T): T {
      check(!held) { "再入した" }
      held = true
      acquired++
      try {
        return block()
      } finally {
        held = false
      }
    }
  }

  // ---- テスト用の集約・イベント・Repository ----

  private data class Incremented(val counterId: Long, val by: Int) : DomainEvent
  private data class CounterRemoved(val counterId: Long) : DomainEvent
  private data class Mirrored(val mirrorId: Long, val total: Int) : DomainEvent

  private class Counter(override val id: Long?, var count: Int) : AggregateRoot<Long>() {
    fun increment(by: Int) {
      count += by
      record(Incremented(checkNotNull(id), by))
    }

    fun remove() = record(CounterRemoved(checkNotNull(id)))
  }

  private class Mirror(override val id: Long?, var total: Int) : AggregateRoot<Long>() {
    fun add(by: Int) {
      total += by
      record(Mirrored(checkNotNull(id), total))
    }
  }

  private class CounterRepository(private val db: FakeDb) : AggregateRepository<Long, Counter> {
    /** 消すと失敗する（外部キーの違反の代わり）。 */
    var failOnDelete = false

    /** 読んだ回数と、保存に渡された DB の姿（数。行が無ければ null）。 */
    var loads = 0
    val storedPassed = mutableListOf<Int?>()

    override suspend fun load(id: Long, access: UnitOfWork.Access): Counter? {
      check(db.inTransaction)
      loads++
      return db.counters[id]?.let { Counter(id, it) }
    }

    override fun copyOf(aggregate: Counter) = Counter(aggregate.id, aggregate.count)

    override suspend fun save(aggregate: Counter, stored: Counter?, access: UnitOfWork.Access): Long {
      check(db.inTransaction)
      storedPassed += stored?.count
      val id = aggregate.id ?: db.nextId++
      db.counters[id] = aggregate.count
      return id
    }

    override suspend fun delete(id: Long, access: UnitOfWork.Access) {
      check(db.inTransaction)
      check(!failOnDelete) { "外部キーの違反" }
      db.counters.remove(id)
    }
  }

  private class MirrorRepository(private val db: FakeDb) : AggregateRepository<Long, Mirror> {
    override suspend fun load(id: Long, access: UnitOfWork.Access): Mirror? = db.mirrors[id]?.let { Mirror(id, it) }

    override fun copyOf(aggregate: Mirror) = Mirror(aggregate.id, aggregate.total)

    override suspend fun save(aggregate: Mirror, stored: Mirror?, access: UnitOfWork.Access): Long {
      check(db.inTransaction)
      val id = checkNotNull(aggregate.id) { "鏡は数と同じ id で作る" }
      db.mirrors[id] = aggregate.total
      return id
    }

    override suspend fun delete(id: Long, access: UnitOfWork.Access) {
      db.mirrors.remove(id)
    }
  }

  // ---- テスト用のポリシー ----

  /** 数が増えたら、同じ id の鏡にも足す（無ければ 0 から作る）。 */
  private class MirrorPolicy(private val mirrors: MirrorRepository, private val db: FakeDb) : Policy {
    var calledInTransaction = true

    override fun handles(event: DomainEvent) = event is Incremented

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
      event as Incremented
      calledInTransaction = calledInTransaction && db.inTransaction
      val mirror = scope.load(mirrors, event.counterId) ?: Mirror(event.counterId, 0)
      mirror.add(event.by)
      scope.save(mirrors, mirror)
    }
  }

  /** 鏡が変わったら、集約の外の記録に書き足す（取り消しでは消す）。ポリシーが出したイベントも処理されることを見る。 */
  private class AuditPolicy(private val db: FakeDb) : Policy {
    override fun handles(event: DomainEvent) = event is Mirrored

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
      event as Mirrored
      val line = "mirror ${event.mirrorId} = ${event.total}"
      db.audit += line
      scope.onUndo { db.audit.remove(line) }
    }
  }

  /** 数が消えるとき、消える集約をまだ読めることを記録する。 */
  private class RemovalPolicy(private val counters: CounterRepository, private val db: FakeDb) : Policy {
    override fun handles(event: DomainEvent) = event is CounterRemoved

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
      event as CounterRemoved
      val counter = checkNotNull(scope.load(counters, event.counterId)) { "消える集約を読めない" }
      db.audit += "removed ${event.counterId} at ${counter.count}"
    }
  }

  private class FailingPolicy : Policy {
    override fun handles(event: DomainEvent) = event is Mirrored

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope): Unit = throw IllegalStateException("ポリシーの失敗")
  }

  /** 数が増えたら、また同じ数を増やす（輪）。 */
  private class LoopingPolicy(private val counters: CounterRepository) : Policy {
    override fun handles(event: DomainEvent) = event is Incremented

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
      event as Incremented
      val counter = checkNotNull(scope.load(counters, event.counterId))
      counter.increment(1)
      scope.save(counters, counter)
    }
  }

  // ---- 組み立て ----

  private val db = FakeDb()
  private val lock = FakeWriteLock()
  private val counters = CounterRepository(db)
  private val mirrors = MirrorRepository(db)
  private val mirrorPolicy = MirrorPolicy(mirrors, db)
  private val auditPolicy = AuditPolicy(db)

  private val outbox = FakeOutbox()

  private fun unitOfWork(vararg policies: Policy) = UnitOfWork(lock, FakeTransactionRunner(db), linkedSetOf(*policies), outbox)

  private val standard get() = unitOfWork(mirrorPolicy, auditPolicy, RemovalPolicy(counters, db))

  private suspend fun UnitOfWorkScope.increment(id: Long, by: Int) {
    val counter = checkNotNull(load(counters, id))
    counter.increment(by)
    save(counters, counter)
  }

  // ---- 保存に渡す DB の姿 ----

  @Test
  fun save_passesTheImageReadAtLoad_withoutReadingAgain() = runTest {
    db.counters[1] = 5

    unitOfWork().run { increment(1, 2) }

    // 読んだときの写し（直す前の 5）を渡し、保存のために読み直さない。
    assertEquals(listOf<Int?>(5), counters.storedPassed)
    assertEquals(1, counters.loads)
    assertEquals(7, db.counters[1])
  }

  @Test
  fun saveAgain_passesWhatTheFirstSaveWrote() = runTest {
    db.counters[1] = 5

    unitOfWork().run {
      val counter = checkNotNull(load(counters, 1L))
      counter.increment(2)
      save(counters, counter)
      counter.increment(3)
      save(counters, counter)
    }

    // 2 回目は、1 回目に書いた姿（7）を DB から読み直して渡す。
    assertEquals(listOf<Int?>(5, 7), counters.storedPassed)
    assertEquals(10, db.counters[1])
  }

  @Test
  fun saveWithoutLoad_readsTheCurrentImage_andNewAggregateHasNone() = runTest {
    db.counters[1] = 5

    unitOfWork().run {
      save(counters, Counter(1L, 9))
      save(counters, Counter(null, 1))
    }

    assertEquals(listOf<Int?>(5, null), counters.storedPassed)
  }

  // ---- 書き込みとポリシー ----

  @Test
  fun savedEvents_reachPoliciesInTheSameTransaction_andPolicyEventsAreHandledToo() = runTest {
    db.counters[1] = 5

    standard.run { increment(1, 2) }

    assertEquals(7, db.counters[1])
    assertEquals(2, db.mirrors[1])
    assertTrue("ポリシーがトランザクションの外で呼ばれた", mirrorPolicy.calledInTransaction)
    // 鏡のポリシーが出したイベント（Mirrored）も処理された。
    assertEquals(listOf("mirror 1 = 2"), db.audit)
  }

  @Test
  fun policyFailure_writesNothing_includingTheAggregateSave() = runTest {
    db.counters[1] = 5
    var committed = false
    var rolledBack = false

    val result = runCatching {
      unitOfWork(mirrorPolicy, FailingPolicy()).run {
        afterCommit { committed = true }
        afterRollback { rolledBack = true }
        increment(1, 2)
      }
    }

    assertTrue(result.exceptionOrNull() is IllegalStateException)

    assertEquals(5, db.counters[1])
    assertNull(db.mirrors[1])
    assertFalse(committed)
    assertTrue(rolledBack)
  }

  @Test
  fun policyOrder_doesNotChangeTheResult() = runTest {
    db.counters[1] = 0
    unitOfWork(mirrorPolicy, auditPolicy).run { increment(1, 3) }
    val forward = db.copyState()

    db.restore(Triple(mapOf(1L to 0), emptyMap(), emptyList()))
    unitOfWork(auditPolicy, mirrorPolicy).run { increment(1, 3) }

    assertEquals(forward, db.copyState())
  }

  @Test
  fun eventsAreHandledFirstInFirstOut() = runTest {
    db.counters[1] = 0
    db.counters[2] = 0

    standard.run {
      increment(1, 1)
      increment(2, 1)
      increment(1, 1)
    }

    assertEquals(listOf("mirror 1 = 1", "mirror 2 = 1", "mirror 1 = 2"), db.audit)
  }

  @Test
  fun delete_happensAfterPolicies_soPoliciesCanStillReadTheDeletedAggregate() = runTest {
    db.counters[1] = 9

    standard.run {
      val counter = checkNotNull(load(counters, 1L))
      counter.remove()
      delete(counters, counter)
    }

    assertEquals(listOf("removed 1 at 9"), db.audit)
    assertNull(db.counters[1])
  }

  @Test
  fun loopingPolicies_failAndWriteNothing() = runTest {
    db.counters[1] = 0

    val error = runCatching { unitOfWork(LoopingPolicy(counters)).run { increment(1, 1) } }.exceptionOrNull()

    assertTrue(error is IllegalStateException && error.message.orEmpty().contains("輪"))
    assertEquals(0, db.counters[1])
  }

  @Test
  fun afterCommitFailure_doesNotUndoTheCommit() = runTest {
    db.counters[1] = 0
    var laterHookRan = false
    var rolledBack = false

    standard.run {
      afterCommit { throw IllegalStateException("コミットの後の失敗") }
      afterCommit { laterHookRan = true }
      afterRollback { rolledBack = true }
      increment(1, 1)
    }

    assertEquals(1, db.counters[1])
    assertTrue(laterHookRan)
    assertFalse("コミットしたのにロールバックの後の処理が呼ばれた", rolledBack)
  }

  @Test
  fun scope_cannotBeUsedAfterTheUnitOfWorkEnds() = runTest {
    db.counters[1] = 0
    val leaked = standard.run { this }

    assertTrue(runCatching { leaked.load(counters, 1L) }.exceptionOrNull() is IllegalStateException)
  }

  // ---- ロック ----

  @Test
  fun run_holdsTheWriteLock() = runTest {
    db.counters[1] = 0
    var heldInside = false

    standard.run {
      heldInside = lock.held
      increment(1, 1)
    }

    assertTrue(heldInside)
    assertEquals(1, lock.acquired)
    assertFalse(lock.held)
  }

  // ---- 後で処理するイベント（アウトボックス → adr/0074） ----

  private data class Deferred(val name: String) : DeferredEvent

  @Test
  fun defer_writesOnceToTheOutbox_andSchedulesAfterCommit() = runTest {
    db.counters[1] = 0
    var scheduledAtCommitHook = -1

    standard.run {
      increment(1, 1)
      defer(Deferred("a"))
      defer(Deferred("a"))
      afterCommit { scheduledAtCommitHook = outbox.scheduled }
    }

    assertEquals(setOf<DeferredEvent>(Deferred("a")), outbox.pending)
    // 予約はコミットの後（ほかの afterCommit より先）に 1 回。
    assertEquals(1, outbox.scheduled)
    assertEquals(1, scheduledAtCommitHook)
  }

  @Test
  fun defer_isDroppedOnRollback_andNotScheduled() = runTest {
    db.counters[1] = 0

    runCatching {
      standard.run {
        defer(Deferred("a"))
        increment(1, 1)
        error("失敗")
      }
    }

    assertTrue(outbox.pending.isEmpty())
    assertEquals(0, outbox.scheduled)
    assertEquals(0, db.counters[1])
  }

  @Test
  fun completeDeferred_removesTheEvent_withoutScheduling() = runTest {
    outbox.add(listOf(Deferred("a"), Deferred("b")))

    standard.run { completeDeferred(Deferred("a")) }

    assertEquals(setOf<DeferredEvent>(Deferred("b")), outbox.pending)
    assertEquals(0, outbox.scheduled)
  }

  @Test
  fun deferredByPolicy_isWritten() = runTest {
    db.counters[1] = 0
    val deferring = object : Policy {
      override fun handles(event: DomainEvent) = event is Incremented
      override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) = scope.defer(Deferred("from policy"))
    }

    unitOfWork(deferring).run { increment(1, 1) }

    assertEquals(setOf<DeferredEvent>(Deferred("from policy")), outbox.pending)
    assertEquals(1, outbox.scheduled)
  }

  // ---- 取り消し ----

  @Test
  fun undo_restoresAggregatesWrittenByPolicies_removesCreatedOnes_andRunsUndoSteps() = runTest {
    db.counters[1] = 5
    db.mirrors[1] = 40
    val unitOfWork = standard
    val before = db.copyState()

    val (createdId, token) = unitOfWork.runUndoable {
      increment(1, 2)
      save(counters, Counter(null, 1))
    }
    assertEquals(42, db.mirrors[1])
    assertEquals(1, db.counters[createdId])

    assertTrue(unitOfWork.undo(token))

    // 鏡（ポリシーの中で直した集約）も、書き足した記録も戻る。新しく作った数は消える。
    assertEquals(before, db.copyState())
  }

  @Test
  fun undo_bringsBackADeletedAggregateWithTheSameId() = runTest {
    db.counters[1] = 9
    val unitOfWork = standard

    val token = unitOfWork.runUndoable {
      val counter = checkNotNull(load(counters, 1L))
      counter.remove()
      delete(counters, counter)
    }.undoToken
    assertNull(db.counters[1])

    assertTrue(unitOfWork.undo(token))
    assertEquals(9, db.counters[1])
  }

  @Test
  fun undo_onlyTheLatestToken() = runTest {
    db.counters[1] = 0
    db.counters[2] = 0
    val unitOfWork = standard
    val first = unitOfWork.runUndoable { increment(1, 1) }.undoToken
    val second = unitOfWork.runUndoable { increment(2, 1) }.undoToken

    assertFalse(unitOfWork.undo(first))
    assertEquals(1, db.counters[1])
    assertTrue(unitOfWork.undo(second))
    assertFalse("同じ控えを 2 回は戻さない", unitOfWork.undo(second))
  }

  @Test
  fun laterWriteToTheSameAggregate_discardsTheUndo() = runTest {
    db.counters[1] = 0
    val unitOfWork = standard
    val token = unitOfWork.runUndoable { increment(1, 1) }.undoToken

    unitOfWork.run { increment(1, 1) }

    // 控えの集約を、控えを取らない書き込みが直した。戻すと新しい変更を消してしまうので戻さない。
    assertFalse(unitOfWork.undo(token))
    assertEquals(2, db.counters[1])
  }

  @Test
  fun undoableWriteThatWritesNothing_keepsThePreviousUndo() = runTest {
    db.counters[1] = 0
    val unitOfWork = standard
    val token = unitOfWork.runUndoable { increment(1, 1) }.undoToken

    val nothing = unitOfWork.runUndoable { load(counters, 1L) }.undoToken

    assertFalse(unitOfWork.undo(nothing))
    assertTrue(unitOfWork.undo(token))
    assertEquals(0, db.counters[1])
  }

  @Test
  fun undoThatCannotBeApplied_changesNothing_andDiscardsTheUndo() = runTest {
    db.counters[1] = 0
    val unitOfWork = standard
    val (createdId, token) = unitOfWork.runUndoable { save(counters, Counter(null, 3)) }
    counters.failOnDelete = true

    assertFalse(unitOfWork.undo(token))
    assertEquals(3, db.counters[createdId])

    counters.failOnDelete = false
    assertFalse("戻せなかった控えは捨てる", unitOfWork.undo(token))
  }

  @Test
  fun writeThatDoesNotTouchTheUndoneAggregates_keepsTheUndo() = runTest {
    db.counters[1] = 0
    db.counters[2] = 0
    val unitOfWork = unitOfWork()
    val token = unitOfWork.runUndoable { increment(1, 1) }.undoToken

    unitOfWork.run { increment(2, 1) }

    assertTrue(unitOfWork.undo(token))
    assertEquals(0, db.counters[1])
    assertEquals(1, db.counters[2])
  }
}
