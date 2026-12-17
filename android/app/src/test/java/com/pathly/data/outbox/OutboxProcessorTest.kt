package com.pathly.data.outbox

import com.pathly.data.local.dao.OutboxDao
import com.pathly.data.local.entity.OutboxEventEntity
import com.pathly.data.local.entity.OutboxEventEntity.Companion.TYPE_RESOLVE_PLACE_NAME
import com.pathly.data.local.entity.OutboxEventEntity.Companion.TYPE_RESOLVE_PLACE_REGION
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.usecase.ResolvePlaceNameUseCase
import com.pathly.domain.usecase.ResolvePlaceRegionUseCase
import com.pathly.testing.n
import com.pathly.testing.uuid
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.uuid.Uuid

/**
 * アウトボックスの処理の順と再試行（→ adr/0074・adr/0029 の「続けて失敗したらやめる」）。
 * 表はメモリの偽物、名前・地域のアプリケーションサービスはモック（済んだらイベントを消すところまでを真似る）。
 */
class OutboxProcessorTest {

  private val rows = mutableListOf<OutboxEventEntity>()
  private val dao = mockk<OutboxDao>().also {
    coEvery { it.oldest(any(), any()) } answers { rows.filter { r -> r.id > firstArg<Long>() }.sortedBy { r -> r.id }.take(secondArg()) }
  }
  private val names = mockk<ResolvePlaceNameUseCase>()
  private val regions = mockk<ResolvePlaceRegionUseCase>()
  private val processor = OutboxProcessor(dao, names, regions)

  /** 処理した順（種類の頭文字と場所の id）。 */
  private val handled = mutableListOf<String>()

  private fun row(id: Long, type: String, placeId: Long = id) = OutboxEventEntity(id, type, uuid(placeId), Date(0)).also { rows += it }

  private fun namesAnswer(outcome: (Long) -> ResolvePlaceNameUseCase.Outcome) = coEvery { names.resolveDeferred(any()) } answers {
    val placeId = placeIdArg(firstArg())
    handled += "n$placeId"
    outcome(placeId).also { if (it != ResolvePlaceNameUseCase.Outcome.NOT_ATTEMPTED) rows.removeAll { r -> r.type == TYPE_RESOLVE_PLACE_NAME && r.placeId == uuid(placeId) } }
  }

  private fun regionsAnswer(outcome: (Long) -> ResolvePlaceRegionUseCase.Outcome) = coEvery { regions.resolveDeferred(any()) } answers {
    val placeId = placeIdArg(firstArg())
    handled += "r$placeId"
    outcome(placeId).also { if (it == ResolvePlaceRegionUseCase.Outcome.DONE) rows.removeAll { r -> r.type == TYPE_RESOLVE_PLACE_REGION && r.placeId == uuid(placeId) } }
  }

  /** mockk は値クラスを中身（Uuid）のまま渡すことがある。場所の id は [uuid] で作った数で見る。 */
  private fun placeIdArg(arg: Any): Long = if (arg is PlaceId) arg.value.n else (arg as Uuid).n

  @Test
  fun processesOldestFirst_untilNoneLeft_acrossBatches() = runTest {
    (1L..45L).forEach { row(it, if (it % 2 == 0L) TYPE_RESOLVE_PLACE_REGION else TYPE_RESOLVE_PLACE_NAME) }
    namesAnswer { ResolvePlaceNameUseCase.Outcome.DONE }
    regionsAnswer { ResolvePlaceRegionUseCase.Outcome.DONE }

    assertTrue(processor.processAll())

    assertEquals((1L..45L).map { if (it % 2 == 0L) "r$it" else "n$it" }, handled)
    assertTrue(rows.isEmpty())
  }

  @Test
  fun offlineName_isKeptForRetry_andTheRestAreStillProcessed() = runTest {
    row(1, TYPE_RESOLVE_PLACE_NAME)
    row(2, TYPE_RESOLVE_PLACE_REGION)
    namesAnswer { ResolvePlaceNameUseCase.Outcome.NOT_ATTEMPTED }
    regionsAnswer { ResolvePlaceRegionUseCase.Outcome.DONE }

    assertFalse(processor.processAll())

    assertEquals(listOf("n1", "r2"), handled)
    assertEquals(listOf(1L), rows.map { it.id })
  }

  @Test
  fun regionFailuresInARow_stopRegionsForThisRun_butNamesContinue() = runTest {
    (1L..5L).forEach { row(it, TYPE_RESOLVE_PLACE_REGION) }
    row(6, TYPE_RESOLVE_PLACE_NAME)
    regionsAnswer { ResolvePlaceRegionUseCase.Outcome.FAILED }
    namesAnswer { ResolvePlaceNameUseCase.Outcome.DONE }

    assertFalse(processor.processAll())

    // 続けて 3 件失敗したら、この回は地域を引かない（通信断とみる）。名前は続ける。
    assertEquals(listOf("r1", "r2", "r3", "n6"), handled)
    assertEquals(listOf(1L, 2L, 3L, 4L, 5L), rows.map { it.id })
  }

  @Test
  fun oneRegionFailure_doesNotStopTheOthers() = runTest {
    (1L..4L).forEach { row(it, TYPE_RESOLVE_PLACE_REGION) }
    regionsAnswer { if (it == 1L) ResolvePlaceRegionUseCase.Outcome.FAILED else ResolvePlaceRegionUseCase.Outcome.DONE }

    assertFalse(processor.processAll())

    assertEquals(listOf("r1", "r2", "r3", "r4"), handled)
    assertEquals(listOf(1L), rows.map { it.id })
  }

  @Test
  fun geocoderUnavailable_keepsRegionsWithoutRetrying() = runTest {
    row(1, TYPE_RESOLVE_PLACE_REGION)
    row(2, TYPE_RESOLVE_PLACE_REGION)
    regionsAnswer { ResolvePlaceRegionUseCase.Outcome.UNAVAILABLE }

    // この端末では引けないので、再試行を積まない（次の起動で予約し直す）。
    assertTrue(processor.processAll())

    assertEquals(listOf("r1"), handled)
    assertEquals(2, rows.size)
  }

  @Test
  fun oneEventThatKeepsFailing_doesNotBlockTheRest() = runTest {
    row(1, TYPE_RESOLVE_PLACE_NAME)
    row(2, TYPE_RESOLVE_PLACE_NAME)
    namesAnswer { if (it == 1L) throw IllegalStateException("落ちる") else ResolvePlaceNameUseCase.Outcome.DONE }

    assertFalse(processor.processAll())

    assertEquals(listOf("n1", "n2"), handled)
    assertEquals("落ちた仕事は残して次の回に引き直す", listOf(1L), rows.map { it.id })
  }
}
