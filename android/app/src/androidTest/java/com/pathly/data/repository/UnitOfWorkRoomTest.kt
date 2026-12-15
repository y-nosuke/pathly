package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.data.local.dao.PlaceDao
import com.pathly.data.local.entity.OutboxEventEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.outbox.RoomOutbox
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.policy.Policy
import com.pathly.domain.shared.AggregateRepository
import com.pathly.domain.shared.AggregateRoot
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock

/**
 * Unit of Work が本物の Room で 1 つのトランザクションになることを確かめる（→ docs/designs/domain-model.md の「書き込みの流れ」）。
 * ポリシーが失敗すると、ブロックで保存した集約もポリシーが書いた集約も DB に残らない。
 *
 * テスト用の集約（名前だけを持つ場所）を、`places` の表に読み書きする。本物の集約の Repository は各集約の Issue で作る。
 */
@RunWith(AndroidJUnit4::class)
class UnitOfWorkRoomTest {

  private data class Renamed(val placeId: PlaceId) : DomainEvent

  private class NamedPlace(override val id: PlaceId?, var name: String?) : AggregateRoot<PlaceId>() {
    fun rename(newName: String) {
      name = newName
      record(Renamed(checkNotNull(id)))
    }
  }

  private class NamedPlaceRepository(private val placeDao: PlaceDao, private val insertPlace: suspend (PlaceEntity) -> Long) : AggregateRepository<PlaceId, NamedPlace> {
    override suspend fun load(id: PlaceId, access: UnitOfWork.Access): NamedPlace? = placeDao.getById(id.value)?.let { NamedPlace(PlaceId(it.id), it.name) }

    override fun copyOf(aggregate: NamedPlace) = NamedPlace(aggregate.id, aggregate.name)

    override suspend fun save(aggregate: NamedPlace, stored: NamedPlace?, access: UnitOfWork.Access): PlaceId {
      val existing = aggregate.id?.let { placeDao.getById(it.value) }
      if (existing != null) {
        placeDao.update(existing.copy(name = aggregate.name))
        return PlaceId(existing.id)
      }
      val entity = PlaceEntity(id = aggregate.id?.value ?: 0, name = aggregate.name, latitude = 35.0, longitude = 135.0)
      return PlaceId(insertPlace(entity))
    }

    override suspend fun delete(id: PlaceId, access: UnitOfWork.Access) = placeDao.deleteById(id.value)
  }

  /** 名前が変わったら、別の場所を 1 つ作る（ポリシーが書いた集約も戻ることを見る）。 */
  private class CreateCompanionPolicy(private val places: NamedPlaceRepository) : Policy {
    override fun handles(event: DomainEvent) = event is Renamed

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
      scope.save(places, NamedPlace(null, "相方"))
    }
  }

  private class FailingPolicy : Policy {
    override fun handles(event: DomainEvent) = event is Renamed

    override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope): Unit = throw IllegalStateException("ポリシーの失敗")
  }

  private lateinit var database: PathlyDatabase
  private lateinit var places: NamedPlaceRepository
  private var placeId = PlaceId(0)

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java).build()
    places = NamedPlaceRepository(database.placeDao()) { database.placeAggregateDao().insertPlace(it) }
    placeId = PlaceId(database.placeAggregateDao().insertPlace(PlaceEntity(name = "前の名前", latitude = 35.0, longitude = 135.0)))
  }

  @After
  fun tearDown() {
    database.close()
  }

  private var scheduled = 0

  private fun unitOfWork(vararg policies: Policy) = UnitOfWork(
    SessionWriteLock(),
    RoomTransactionRunner(database),
    linkedSetOf(*policies),
    RoomOutbox(database.outboxDao(), Clock.systemUTC()) { scheduled++ },
  )

  private suspend fun outboxRows() = database.outboxDao().oldest(afterId = 0, limit = 100).map { it.type to it.placeId }

  private suspend fun UnitOfWorkScope.renamePlace(newName: String) {
    val place = checkNotNull(load(places, placeId))
    place.rename(newName)
    save(places, place)
  }

  @Test
  fun policyWritesCommitTogetherWithTheAggregate() = runTest {
    unitOfWork(CreateCompanionPolicy(places)).run { renamePlace("新しい名前") }

    val all = database.placeDao().getAll()
    assertEquals("新しい名前", all.single { it.id == placeId.value }.name)
    assertEquals(1, all.count { it.name == "相方" })
  }

  @Test
  fun policyFailure_leavesNothingInTheDatabase() = runTest {
    val result = runCatching {
      unitOfWork(CreateCompanionPolicy(places), FailingPolicy()).run {
        renamePlace("新しい名前")
        save(places, NamedPlace(null, "ブロックで作った場所"))
      }
    }

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    val all = database.placeDao().getAll()
    assertEquals(listOf("前の名前"), all.map { it.name })
  }

  @Test
  fun undo_restoresTheRowsInRoom() = runTest {
    val unitOfWork = unitOfWork(CreateCompanionPolicy(places))
    val token = unitOfWork.runUndoable { renamePlace("新しい名前") }.undoToken

    assertTrue(unitOfWork.undo(token))

    val all = database.placeDao().getAll()
    assertEquals(listOf("前の名前"), all.map { it.name })
  }

  @Test
  fun deletedAggregateComesBackWithTheSameId() = runTest {
    val unitOfWork = unitOfWork()
    val token = unitOfWork.runUndoable { delete(places, checkNotNull(load(places, placeId))) }.undoToken
    assertNull(database.placeDao().getById(placeId.value))

    assertTrue(unitOfWork.undo(token))

    assertEquals("前の名前", database.placeDao().getById(placeId.value)?.name)
  }

  @Test
  fun deferredEvent_isWrittenWithTheAggregate_andScheduledAfterCommit() = runTest {
    unitOfWork().run {
      renamePlace("新しい名前")
      defer(ResolvePlaceName(placeId))
      defer(ResolvePlaceName(placeId))
    }

    assertEquals(listOf(OutboxEventEntity.TYPE_RESOLVE_PLACE_NAME to placeId.value), outboxRows())
    assertEquals(1, scheduled)
  }

  @Test
  fun deferredEvent_isRolledBackWithTheAggregate() = runTest {
    val result = runCatching {
      unitOfWork(FailingPolicy()).run {
        renamePlace("新しい名前")
        defer(ResolvePlaceName(placeId))
      }
    }

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertTrue(outboxRows().isEmpty())
    assertEquals(0, scheduled)
  }

  @Test
  fun deletingThePlace_removesItsEvents() = runTest {
    unitOfWork().run { defer(ResolvePlaceRegion(placeId)) }

    unitOfWork().run { delete(places, checkNotNull(load(places, placeId))) }

    // 外部キーの CASCADE（アウトボックスは集約ではないので、確認を遅らせた外部キーにしない → adr/0074）。
    assertTrue(outboxRows().isEmpty())
  }
}
