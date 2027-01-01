package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.GoogleMapPoiEntity
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityToLink
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceSearchResult
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.testing.version
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 場所の確保（`PlaceAllocation`）を本物の Room と Unit of Work で通す（→ adr/0073・docs/designs/domain-model.md の「場所」）。
 * 保存の前に振る id が、消した場所の id を使い直さず、1 回の書き込みで 2 つ作っても重ならないこと、寄せ先を DB から引けることを見る。
 * 寄せ方の場面はユニットテスト（`PlaceAllocationTest`）にある。
 */
@RunWith(AndroidJUnit4::class)
class PlaceAllocationRoomTest {

  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit

  private val here = Coordinate(35.0, 139.0)

  @Before
  fun setup() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java).build()
    kit = PlaceAggregateTestKit(database)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private suspend fun createNew(anchor: Coordinate = here, name: String? = null) = kit.unitOfWork.run {
    kit.allocation.forUser(this, anchor, facility = null, PlaceName.of(name), newPlace = true, markResolved = true)
  }

  @Test
  fun placesWithin_areListedInTheOrderTheyWouldBeJoined_withNames() = runBlocking {
    val older = createNew(name = "古い方").placeId
    val newer = createNew(anchor = Coordinate(35.0001, 139.0), name = "新しい方").placeId
    createNew(anchor = Coordinate(35.001, 139.0), name = "遠い") // 約 110m 先
    val queries = RoomPlaceAllocationQueries(database.placeAggregateDao())

    val within = queries.loadPlacesWithin(here, 30.0)

    assertEquals(listOf(older.value, newer.value), within.map { it.placeId })
    assertEquals(listOf("古い方", "新しい方"), within.map { it.name })
    assertEquals("先頭が座標で寄せる先", queries.loadNearestPlaceWithin(here, 30.0), older)
  }

  @Test
  fun nearestPlace_isJoined_evenWhenAnOlderOneIsWithinRange() = runBlocking {
    val older = createNew(anchor = Coordinate(35.0002, 139.0), name = "古いが遠い").placeId // 約 22m 先
    val newer = createNew(anchor = Coordinate(35.00002, 139.0), name = "新しくて近い").placeId
    val queries = RoomPlaceAllocationQueries(database.placeAggregateDao())

    assertEquals(newer, queries.loadNearestPlaceWithin(here, 30.0))
    assertEquals(listOf(newer.value, older.value), queries.loadPlacesWithin(here, 30.0).map { it.placeId })
  }

  @Test
  fun newPlace_isSavedWithTheIssuedId() = runBlocking {
    val allocated = createNew(name = "売店")

    assertTrue(allocated.created)
    val row = checkNotNull(database.placeDao().getById(allocated.placeId.value))
    assertEquals("売店", row.name)
    assertEquals(PlaceSource.USER.name, row.source)
    assertEquals(here.latitude, row.latitude, 0.0)
  }

  @Test
  fun newPlace_getsAnIdIssuedByTheApp_andADeletedIdIsNotReused() = runBlocking {
    val first = createNew().placeId
    database.placeAggregateDao().deletePlace(first.value)

    val second = createNew().placeId

    assertEquals("作るときに振る v7 の UUID（→ adr/0077）", 7, second.value.version)
    assertNotEquals("消した場所の id は使い直さない", first, second)
  }

  @Test
  fun twoPlacesInOneWrite_getDistinctIds() = runBlocking {
    val (a, b) = kit.unitOfWork.run {
      kit.allocation.forUser(this, here, facility = null, name = null, newPlace = true, markResolved = true) to
        kit.allocation.forUser(this, here, facility = null, name = null, newPlace = true, markResolved = true)
    }

    assertNotEquals(a.placeId, b.placeId)
    assertEquals(2, database.placeDao().getAll().size)
  }

  @Test
  fun reusesPlaceWithin30m_andPlaceHoldingTheFacility() = runBlocking {
    val near = createNew().placeId
    val farWithFacility = PlaceId(PlaceEntity(latitude = 36.0, longitude = 140.0).also { database.placeAggregateDao().insertPlace(it) }.id)
    database.placeAggregateDao().upsertGooglePlace(GooglePlaceEntity(farWithFacility.value, "gp-9", "スタバ"))

    val byCoordinate = kit.unitOfWork.run { kit.allocation.forDetectedStay(this, Coordinate(35.0001, 139.0)) }
    val byFacility = kit.unitOfWork.run {
      kit.allocation.forUser(this, here, FacilityToLink(FacilityLink("gp-9", "スタバ")), name = null, newPlace = false, markResolved = true)
    }

    assertEquals(near, byCoordinate.placeId)
    assertEquals(farWithFacility, byFacility.placeId)
    assertEquals(2, database.placeDao().getAll().size)
  }

  // ---- 地図のアイコンの ID（→ adr/0083） ----

  private val icon = PickedFacility.OnMap("poi-1", "神社")

  private suspend fun allocate(facility: PickedFacility) = kit.facilities.resolve(facility).let { toLink ->
    kit.unitOfWork.run { kit.allocation.forUser(this, here, toLink, name = null, newPlace = false, markResolved = true) }
  }

  @Test
  fun mapIcon_registeredOffline_showsItsName_thenIsConfirmedWhenBackOnline() = runBlocking {
    val placeId = allocate(icon).placeId

    // 確かめるまでは、アイコンに出ていた名前で出す。施設の情報は「未取得」のまま。
    assertNull(database.googlePlaceDao().getByPlace(placeId.value))
    val before = checkNotNull(kit.placeQueries.observePlace(placeId.value).first())
    assertEquals("神社", before.displayName)
    assertNull(before.place.googlePlaceId)
    assertEquals("神社", kit.placeOperations.placeOf(placeId.value)?.googleName)
    assertEquals(placeId, kit.facilities.findHolder(icon))

    kit.nameLookup.byMapPoi["poi-1"] = PlaceNameLookup.Result.Found(FacilityLink("gp-shrine", "神社", "住所"))
    kit.outboxProcessor.processAll()

    assertEquals("gp-shrine", database.googlePlaceDao().getByPlace(placeId.value)?.googlePlaceId)
    assertEquals("検索から選んでも同じ場所", placeId, kit.facilities.findHolder(PickedFacility.Confirmed("gp-shrine", "神社")))
    assertEquals("アイコンでも同じ場所", placeId, kit.facilities.findHolder(icon))
  }

  @Test
  fun mapIcon_ofAFacilityRegisteredFromSearch_findsThatPlace_andRemembersTheIcon() = runBlocking {
    kit.facilityDetails["poi-1"] = PlaceSearchResult("gp-shrine", "神社", "住所", null, 35.0, 139.0)
    val placeId = allocate(PickedFacility.Confirmed("gp-shrine", "神社")).placeId

    assertEquals(placeId, kit.facilities.findHolder(icon))

    kit.facilityDetails.clear()
    assertEquals("2 回目は通信しなくても分かる", placeId, kit.facilities.findHolder(icon))
    assertEquals(placeId, allocate(icon).placeId)
    assertEquals(1, database.placeDao().getAll().size)
  }

  @Test
  fun mergingPlaces_keepsBothIcons_andDeletingThePlaceForgetsThem() = runBlocking {
    val kept = allocate(icon).placeId
    val other = PlaceId(PlaceEntity(latitude = 36.0, longitude = 140.0).also { database.placeAggregateDao().insertPlace(it) }.id)
    database.placeAggregateDao().insertMapPois(listOf(GoogleMapPoiEntity("poi-2", other.value, "神社の入口")))

    kit.mergePlaces.merge(fromPlaceId = other.value, intoPlaceId = kept.value)

    assertEquals(listOf("poi-1", "poi-2"), database.placeAggregateDao().mapPois(listOf(kept.value)).map { it.mapPoiId })

    database.placeAggregateDao().deletePlace(kept.value)
    assertNull(kit.facilities.findHolder(icon))
  }
}
