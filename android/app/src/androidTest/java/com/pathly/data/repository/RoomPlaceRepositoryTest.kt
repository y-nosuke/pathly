package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceCategory
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.VisitDate
import com.pathly.testing.uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Date

/**
 * 場所の集約の Repository（[RoomPlaceRepository]）を、本物の Room と Unit of Work で通す（→ docs/designs/domain-model.md の「場所」）。
 *
 * 集約を丸ごと読み書きして、子の表（施設・解決の記録・行きたい・訪問済みの印・履歴）が元どおり往復すること、
 * 変わったところだけを書くこと（行きたいの行は直しても同じ行のまま）、地域と編集が重なっても両方残ることを見る。
 */
@RunWith(AndroidJUnit4::class)
class RoomPlaceRepositoryTest {

  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit
  private var placeId = PlaceId(uuid(0))

  private val base = Instant.ofEpochMilli(1_760_000_000_000L)

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java).build()
    kit = PlaceAggregateTestKit(database)
    placeId = PlaceId(
      PlaceEntity(latitude = 35.0, longitude = 135.0, source = PlaceSource.USER.name, createdAt = Date.from(base), updatedAt = Date.from(base)).also { database.placeAggregateDao().insertPlace(it) }.id,
    )
  }

  @After
  fun tearDown() {
    database.close()
  }

  private suspend fun load(): Place = kit.unitOfWork.run { checkNotNull(load(kit.places, placeId)) }

  private suspend fun edit(block: (Place) -> Unit) = kit.unitOfWork.run {
    val place = checkNotNull(load(kit.places, placeId))
    block(place)
    save(kit.places, place)
  }

  @Test
  fun everyPartRoundTrips() = runBlocking {
    val cafe = FacilityLink("g-cafe", "喫茶店", "京都府", PlaceCategory("cafe", "カフェ"), Coordinate(35.001, 135.001))
    edit { place ->
      place.rename(PlaceName.of("行きつけ"), base.plusSeconds(1))
      place.editNote(Note.of("朝が空いている"), base.plusSeconds(2))
      place.linkFacility(cafe, base.plusSeconds(3))
      place.addWish(Priority.HIGH, base.plusSeconds(4))
      place.fulfillWithoutRecord(place.wish!!.rowId, Priority.HIGH, VisitDate.of(LocalDate.of(2025, 1, 2), LocalDate.of(2026, 1, 1)), ZoneOffset.UTC, PlaceStops.NONE, base.plusSeconds(5))
      place.addWish(Priority.LOW, base.plusSeconds(6))
      place.resolveRegion(PlaceRegion("JP", "京都府", "京都市"), base.plusSeconds(7))
    }

    val place = load()

    assertEquals("行きつけ", place.name?.value)
    assertEquals("朝が空いている", place.note?.value)
    assertEquals(cafe, place.facility)
    assertEquals(base.plusSeconds(3), place.resolution?.resolvedAt)
    assertEquals(Priority.LOW, place.wish?.priority)
    assertEquals(base.plusSeconds(6), place.wish?.wishedAt)
    assertEquals("立ち寄りの無い場所を記録なしで終えると印が付く", base.plusSeconds(5), place.visitedMarkedAt)
    val round = place.fulfillments.single()
    assertEquals(WishFulfillmentSource.UNRECORDED, round.source)
    assertEquals(base.plusSeconds(4), round.wishedAt)
    assertEquals(LocalDate.of(2025, 1, 2).atStartOfDay(ZoneOffset.UTC).toInstant(), round.fulfilledAt)
    assertEquals(PlaceRegion("JP", "京都府", "京都市"), place.region?.region)
    assertEquals("更新日時は名前・メモを直したときだけ進む（地域・施設・行きたいでは変わらない）", base.plusSeconds(2), place.updatedAt)
  }

  @Test
  fun changingPriority_keepsTheSameWishRow_andRemovingDeletesIt() = runBlocking {
    edit { it.addWish(Priority.LOW, base) }
    val rowId = database.wishlistDao().getByPlaceId(placeId.value)!!.id

    edit { it.changeWishPriority(rowId, Priority.HIGH, base.plusSeconds(1)) }

    val row = database.wishlistDao().getByPlaceId(placeId.value)!!
    assertEquals("同じ行を直す（計画などが見ている id を変えない）", rowId, row.id)
    assertEquals(Priority.HIGH.value, row.priority)

    edit { it.removeWish() }

    assertNull(database.wishlistDao().getByPlaceId(placeId.value))
    assertEquals("行かずにやめたのは履歴に残らない", 0, database.wishlistFulfillmentDao().countByPlace(placeId.value))
  }

  @Test
  fun refusingFacility_keepsCurrentLink_andRecordsWhichFacilityItWas() = runBlocking {
    edit { it.linkFacility(FacilityLink("g-mine", "パン屋"), base) }

    edit { it.refuseFacility("g-other", base.plusSeconds(1)) }

    assertEquals("g-mine", database.googlePlaceDao().getByPlace(placeId.value)?.googlePlaceId)
    val resolution = database.placeResolutionDao().getByPlace(placeId.value)!!
    assertEquals("g-other", resolution.sameFacilityGooglePlaceId)
  }

  @Test
  fun visitedMark_isWrittenAndRemoved() = runBlocking {
    edit { it.markVisited(true, PlaceStops.NONE, base) }
    assertNotNull(database.visitedPlaceDao().getByPlaceId(placeId.value))

    edit { it.markVisited(false, PlaceStops.NONE, base.plusSeconds(1)) }
    assertNull(database.visitedPlaceDao().getByPlaceId(placeId.value))
  }

  /**
   * 地域を引いて書くのと、場所の編集の保存が重なっても、どちらも残る（→ #364 の完了の条件）。
   * 以前は地域を列ごとに書いていたので、先に読んだ場所を丸ごと保存すると地域が消えるおそれがあった。
   * 今は両方が Unit of Work を通るので、後から入った方は前の書き込みが終わるのを待ってから読む。
   */
  @Test
  fun regionWrittenWhileEditing_isKeptTogetherWithTheEdit() = runBlocking {
    kit.regionLookup.result = PlaceRegionLookup.Result.Found(PlaceRegion("JP", "東京都", "千代田区"))
    val editLoaded = CompletableDeferred<Unit>()

    val editing = async {
      edit { place ->
        editLoaded.complete(Unit)
        place.rename(PlaceName.of("編集した名前"), base.plusSeconds(1))
      }
    }
    editLoaded.await()
    // 編集が場所を読んだ後で、地域を書きに行く（編集の書き込みが終わるまで待つ）。
    kit.resolveRegion.resolveDeferred(placeId)
    editing.await()

    val after = database.placeDao().getById(placeId.value)!!
    assertEquals("編集した名前", after.name)
    assertEquals("東京都", after.prefecture)
    assertNotNull(after.regionResolvedAt)

    // 逆の順（地域の後に編集）でも両方残る。
    edit { it.rename(PlaceName.of("もう一度"), base.plusSeconds(2)) }
    val again = database.placeDao().getById(placeId.value)!!
    assertEquals("もう一度", again.name)
    assertEquals("東京都", again.prefecture)
    assertTrue(again.regionResolvedAt != null)
  }
}
