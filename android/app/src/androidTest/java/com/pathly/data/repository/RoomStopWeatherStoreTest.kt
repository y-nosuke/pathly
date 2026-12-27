package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.domain.gateway.HourlyWeather
import com.pathly.domain.gateway.WeatherCondition
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.track.Track
import com.pathly.domain.weather.StopWeather
import com.pathly.domain.weather.WeatherSpot
import com.pathly.testing.uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import kotlin.uuid.Uuid

/** 立ち寄りの天気の置き場（[RoomStopWeatherStore]）を本物の Room で通す。→ docs/specs/tracks.md の「立ち寄りの天気」 */
@RunWith(AndroidJUnit4::class)
class RoomStopWeatherStoreTest {

  private lateinit var database: PathlyDatabase
  private lateinit var store: RoomStopWeatherStore
  private var trackId = Uuid.NIL
  private var stopId = Uuid.NIL

  private val t0: Instant = Instant.parse("2026-05-01T00:00:00Z")

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java).allowMainThreadQueries().build()
    store = RoomStopWeatherStore(database.stopWeatherDao())
    val kit = PlaceAggregateTestKit(database)
    val place = PlaceEntity(latitude = 35.0, longitude = 139.0).also { database.placeAggregateDao().insertPlace(it) }.id
    val track = kit.unitOfWork.run {
      val track = Track.start(t0)
      track.addStop(PlaceId(place), StayPeriod(t0, t0.plusSeconds(600)), null, t0)
      save(kit.tracks, track)
    }
    trackId = track.value
    stopId = database.stopDao().getByTrack(trackId).single().id
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun weather(id: Uuid, celsius: Int) = StopWeather(id, WeatherSpot.of(t0, 35.0, 139.0), HourlyWeather(WeatherCondition.RAIN, celsius, 1.5))

  private suspend fun kept() = store.observeOfTrack(trackId).first()

  @Test
  fun savedWeather_readsBack_andIsReplaced() = runTest {
    store.save(weather(stopId, 8))
    store.save(weather(stopId, 9))

    assertEquals(listOf(weather(stopId, 9)), kept())
  }

  @Test
  fun missingStop_isIgnored() = runTest {
    store.save(weather(uuid(999), 8))

    assertEquals(emptyList<StopWeather>(), kept())
  }

  @Test
  fun deletingStop_deletesItsWeather() = runTest {
    store.save(weather(stopId, 8))

    database.trackAggregateDao().deleteStops(listOf(stopId))

    assertEquals(emptyList<StopWeather>(), kept())
  }
}
