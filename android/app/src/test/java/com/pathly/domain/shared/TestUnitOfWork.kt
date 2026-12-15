package com.pathly.domain.shared

import com.pathly.domain.policy.Policy
import com.pathly.domain.repository.TransactionRunner
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * ユニットテスト用の [UnitOfWork]。ロックは本物の [Mutex]、トランザクションは何もしない（ブロックをそのまま行う。
 * 失敗しても戻さない。アウトボックスは [FakeOutbox]）。戻ることを確かめるテストは `UnitOfWorkTest`（偽の DB）・`UnitOfWorkRoomTest`（本物の Room）にある。
 */
fun testUnitOfWork(vararg policies: Policy, outbox: Outbox = FakeOutbox()): UnitOfWork = UnitOfWork(
  lock = object : WriteLock {
    private val mutex = Mutex()
    override suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
  },
  transactions = object : TransactionRunner {
    override suspend fun <T> run(block: suspend () -> T): T = block()
  },
  policies = policies.toSet(),
  outbox = outbox,
)
