package com.pathly.data.outbox

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.GoogleMapPoiEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.OutboxEventEntity.Companion.TYPE_RESOLVE_PLACE_NAME
import com.pathly.data.local.entity.OutboxEventEntity.Companion.TYPE_RESOLVE_PLACE_REGION
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.repository.PlaceAggregateTestKit
import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.shared.Coordinate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date
import kotlin.uuid.Uuid

/**
 * アウトボックスを本物の Room で回す（→ docs/specs/stops.md の「名前が付く条件」・adr/0074）。
 * Places・Geocoder は偽物（[PlaceAggregateTestKit.nameLookup]・[PlaceAggregateTestKit.regionLookup]）で、通信しない。
 */
@RunWith(AndroidJUnit4::class)
class OutboxRoomTest {

  private lateinit var database: PathlyDatabase
  private lateinit var kit: PlaceAggregateTestKit
  private var placeId = Uuid.NIL

  @Before
  fun setup() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java).allowMainThreadQueries().build()
    kit = PlaceAggregateTestKit(database)
    placeId = PlaceEntity(latitude = 35.0, longitude = 139.0, source = "DETECTED").also { database.placeAggregateDao().insertPlace(it) }.id
    val trackId = GpsTrackEntity(startTime = Date(0), endTime = Date(10), isActive = false, createdAt = Date(0), updatedAt = Date(0)).also { database.gpsTrackDao().insertTrack(it) }.id
    database.stopDao().insert(StopEntity(placeId = placeId, trackId = trackId, arrivalTime = Date(0), departureTime = Date(10), note = null, createdAt = Date(0)))
  }

  @After
  fun tearDown() {
    database.close()
  }

  private suspend fun queued() = database.outboxDao().oldest(afterId = 0, limit = 100).map { it.type to it.placeId }

  @Test
  fun reconcile_queuesWhatTheStateSaysIsMissing_once() = runTest {
    // 取り消し・読み込み・前の版から残った場所は、状態から積み直す（→ adr/0074 の「起動時の突き合わせ」）。
    kit.outbox.reconcile()
    kit.outbox.reconcile()

    assertEquals(listOf(TYPE_RESOLVE_PLACE_NAME to placeId, TYPE_RESOLVE_PLACE_REGION to placeId), queued())
    assertEquals(2, kit.outboxScheduled)
  }

  @Test
  fun reconcile_queuesUnconfirmedMapIcon_evenWithoutAnyStop() = runTest {
    // 登録しただけの場所でも、地図のアイコンで選んだ施設なら確かめる（v33 への移行で移した行もここで積まれる → adr/0083）。
    kit.outbox.reconcile()
    val registered = PlaceEntity(latitude = 36.0, longitude = 140.0).also { database.placeAggregateDao().insertPlace(it) }.id
    val untouched = PlaceEntity(latitude = 37.0, longitude = 140.0).also { database.placeAggregateDao().insertPlace(it) }.id
    database.placeAggregateDao().insertMapPois(listOf(GoogleMapPoiEntity("poi-1", registered, "神社")))

    kit.outbox.reconcile()

    val names = queued().filter { it.first == TYPE_RESOLVE_PLACE_NAME }.map { it.second }
    assertEquals(setOf(placeId, registered), names.toSet())
    assertFalse("アイコンの ID が無く立ち寄りも無い場所は、これまでどおり引かない", untouched in names)
  }

  @Test
  fun offline_keepsTheEvents_andBackOnline_resolvesAndEmptiesTheOutbox() = runTest {
    kit.outbox.reconcile()
    kit.nameLookup.result = PlaceNameLookup.Result.NotAttempted
    kit.regionLookup.result = PlaceRegionLookup.Result.Failed

    assertFalse("通信が無ければ再試行に回す", kit.outboxProcessor.processAll())
    assertEquals(2, queued().size)

    kit.nameLookup.result = PlaceNameLookup.Result.Found(FacilityLink("gp-shrine", "神社", "住所", coordinate = Coordinate(35.0001, 139.0001)))
    kit.regionLookup.result = PlaceRegionLookup.Result.Found(PlaceRegion("JP", "東京都", "千代田区"))

    assertTrue(kit.outboxProcessor.processAll())
    assertTrue(queued().isEmpty())
    assertEquals("gp-shrine", database.googlePlaceDao().getByPlace(placeId)?.googlePlaceId)
    assertNotNull(database.placeResolutionDao().getByPlace(placeId))
    assertEquals("東京都", database.placeDao().getById(placeId)?.prefecture)

    // 引いた後は、突き合わせても積み直さない。
    kit.outbox.reconcile()
    assertTrue(queued().isEmpty())
    assertEquals("圏外の 1 回と、戻ってからの 1 回だけ", 2, kit.nameLookup.calls)
  }
}
