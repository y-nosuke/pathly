package com.pathly.di

import com.pathly.data.repository.SessionWriteLock
import com.pathly.domain.policy.Policy
import com.pathly.domain.shared.WriteLock
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import javax.inject.Singleton

/**
 * Unit of Work（`domain/shared/UnitOfWork`）を組み立てるもの。
 * ポリシーは、それぞれ `@Binds @IntoSet` でここに足す（Hilt の集合は順番を保証しないので、ポリシーは順番に頼らない）。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class UnitOfWorkModule {

  @Binds
  @Singleton
  abstract fun bindWriteLock(sessionWriteLock: SessionWriteLock): WriteLock

  /** ポリシーの集合（1 つも無くても組み立てられるように宣言しておく）。 */
  @Multibinds
  abstract fun policies(): Set<Policy>
}
