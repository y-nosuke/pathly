package com.pathly.data.local

import androidx.room.withTransaction
import com.pathly.domain.repository.TransactionRunner
import javax.inject.Inject
import javax.inject.Singleton

/** [TransactionRunner] を Room の `withTransaction` で行う（DAO の `@Transaction` の関数を中で呼んでもよい）。 */
@Singleton
class RoomTransactionRunner @Inject constructor(private val database: PathlyDatabase) : TransactionRunner {
  override suspend fun <T> run(block: suspend () -> T): T = database.withTransaction { block() }
}
