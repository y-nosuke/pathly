package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.domain.model.PlaceSource
import com.pathly.domain.model.PlanGroup
import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.model.newPlanDetail
import com.pathly.domain.model.withDates
import com.pathly.domain.model.withPlacesAdded
import com.pathly.domain.model.withTitleAndNote
import com.pathly.domain.repository.LiveStopRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** 計画の状態の求め直しと変更の履歴を Room の実 DB で通す（→ docs/specs/plans.md の「計画の状態」「変更の履歴」・adr/0054）。 */
@RunWith(AndroidJUnit4::class)
class PlanStatusHistoryIntegrationTest {

  private lateinit var database: PathlyDatabase
  private lateinit var history: PlanHistory
  private lateinit var plans: PlanRepositoryImpl
  private lateinit var tracks: GpsTrackRepositoryImpl
  private var nextId = -1L
  private val zone = ZoneId.systemDefault()
  private val today = LocalDate.of(2026, 11, 30)

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    history = PlanHistory(database.planDao())
    setNow(today, 12)
    val liveStops = mockk<LiveStopRepository>(relaxed = true).also { every { it.currentStop } returns MutableStateFlow(null) }
    plans = PlanRepositoryImpl(database.planDao(), liveStops, history)
    tracks = GpsTrackRepositoryImpl(database.gpsTrackDao(), database.gpsPointDao(), database.smoothedPointDao(), database.stopDao(), history)
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun linking_makesItTraveling_andTheDayPassing_makesItDone_atTheNextMidnight() = runTest {
    val planId = plans.savePlan(newPlanDetail("京都").withDates(today.minusDays(1), 2), null)
    assertEquals("保存した計画は準備中", PlanStatus.PLANNING, statusOf(planId))
    assertEquals("最後の日が今日なら、これから", PlanGroup.UPCOMING, summaryOf(planId).plan.groupOn(today))

    val track = insertTrack(today.minusDays(1))
    plans.linkTrack(planId, track, PlanTrackSource.START)
    assertEquals(PlanStatus.TRAVELING, statusOf(planId))
    assertEquals(PlanGroup.TRAVELING, summaryOf(planId).plan.groupOn(today))

    // 最後の日が過ぎても何も起きないので、開いたとき（読むとき）に気付く。時刻は最後の日の翌日 0:00。
    setNow(today.plusDays(3), 9)
    plans.loadPlan(planId)
    assertEquals(PlanStatus.DONE, statusOf(planId))
    val done = database.planDao().getStatusChanges(planId).last()
    assertEquals(PlanStatusReason.DAY_PASSED.name, done.reason)
    assertEquals(Date.from(today.plusDays(1).atStartOfDay(zone).toInstant()), done.changedAt)
    assertEquals(listOf("TRAVELING" to "LINKED", "DONE" to "DAY_PASSED"), changes(planId))
  }

  @Test
  fun recordingKeepsItTraveling_untilStopped_evenAfterTheLastDay() = runTest {
    val planId = plans.savePlan(newPlanDetail("日帰り").withDates(today.minusDays(1), 1), null)
    val track = insertTrack(today.minusDays(1), active = true)
    plans.linkTrack(planId, track, PlanTrackSource.START)
    assertEquals("記録中は最後の日が過ぎても旅行中", PlanStatus.TRAVELING, statusOf(planId))
    plans.refreshStatuses()
    assertEquals(PlanStatus.TRAVELING, statusOf(planId))

    tracks.finishTrack(track, Date.from(history.now()))

    assertEquals(PlanStatus.DONE, statusOf(planId))
    assertEquals(PlanStatusReason.RECORDING_STOPPED.name, database.planDao().getStatusChanges(planId).last().reason)
  }

  @Test
  fun undatedPlan_usesTheLastLinkedTrackDay_andUnlinkingOrDeletingTheTrack_returnsToPlanning() = runTest {
    val planId = plans.savePlan(newPlanDetail("日付なし"), null)
    val past = insertTrack(today.minusDays(5))
    plans.linkTrack(planId, past, PlanTrackSource.MANUAL)
    assertEquals("経路が始まった日が過ぎていれば、結び付けてすぐ完了", PlanStatus.DONE, statusOf(planId))
    assertEquals(today.minusDays(5), summaryOf(planId).lastDay)

    plans.unlinkTrack(planId, past)
    assertEquals(PlanStatus.PLANNING, statusOf(planId))

    val now = insertTrack(today)
    plans.linkTrack(planId, now, PlanTrackSource.MANUAL)
    assertEquals(PlanStatus.TRAVELING, statusOf(planId))
    // 経路の削除は CASCADE で結び付きが消えるので、経路の側から求め直す。
    tracks.deleteTrack(tracks.getTrackById(now)!!)
    assertEquals(PlanStatus.PLANNING, statusOf(planId))
    assertEquals(
      listOf("DONE" to "LINKED", "PLANNING" to "UNLINKED", "TRAVELING" to "LINKED", "PLANNING" to "TRACK_DELETED"),
      changes(planId),
    )
  }

  @Test
  fun relinkingToAnotherPlan_recomputesTheOldPlanToo() = runTest {
    val a = plans.savePlan(newPlanDetail("A").withDates(today, 1), null)
    val b = plans.savePlan(newPlanDetail("B").withDates(today, 1), null)
    val track = insertTrack(today)
    plans.linkTrack(a, track, PlanTrackSource.START)

    plans.linkTrack(b, track, PlanTrackSource.START)

    assertEquals(PlanStatus.PLANNING, statusOf(a))
    assertEquals(PlanStatus.TRAVELING, statusOf(b))
  }

  @Test
  fun manualDoneAndCancel_stayUntilUndone_andCancelledOrDonePlansAreNotOfferedAtRecordingStart() = runTest {
    val planId = plans.savePlan(newPlanDetail("鎌倉").withDates(today, 1), null)
    plans.setPlanStatus(planId, PlanStatus.DONE)
    assertEquals(PlanStatus.DONE, statusOf(planId))
    assertTrue(database.planDao().getPlan(planId)!!.statusSetManually)
    assertTrue("完了の計画は記録の開始の候補にしない", plans.plansOn(today).isEmpty())

    // 手で付けた状態は自動では変えない。
    plans.linkTrack(planId, insertTrack(today), PlanTrackSource.MANUAL)
    assertEquals(PlanStatus.DONE, statusOf(planId))

    plans.undoPlanStatus(planId)
    assertEquals("取り消すと自動の状態を求め直す", PlanStatus.TRAVELING, statusOf(planId))
    assertFalse(database.planDao().getPlan(planId)!!.statusSetManually)

    plans.setPlanStatus(planId, PlanStatus.CANCELLED)
    assertTrue(plans.plansOn(today).isEmpty())
    assertEquals(PlanGroup.FINISHED, summaryOf(planId).plan.groupOn(today))
    assertEquals(
      listOf("DONE" to "MANUAL", "TRAVELING" to "UNDO", "CANCELLED" to "MANUAL"),
      changes(planId),
    )
  }

  @Test
  fun automaticDone_cannotBeUndone() = runTest {
    val planId = plans.savePlan(newPlanDetail("日付なし"), null)
    plans.linkTrack(planId, insertTrack(today.minusDays(2)), PlanTrackSource.MANUAL)
    assertEquals(PlanStatus.DONE, statusOf(planId))

    plans.undoPlanStatus(planId)

    assertEquals(PlanStatus.DONE, statusOf(planId))
    assertEquals(1, changes(planId).size)
  }

  @Test
  fun everySave_withChangedContent_addsAVersion_withPlaceNamesAndCoordinates() = runTest {
    val a = insertPlace("鶴岡八幡宮")
    val planId = plans.savePlan(newPlanDetail("鎌倉").withPlacesAdded(1, listOf(place(a))) { nextId-- }, null)
    var versions = database.planDao().getVersions(planId)
    assertEquals("最初の保存で最初の版", 1, versions.size)
    assertNull("保存の版は理由なし", versions.single().reason)
    val item = PlanVersionCodec.decode(versions.single().json)!!.items.single()
    assertEquals("鶴岡八幡宮", item.placeName)
    assertEquals(35.0, item.latitude!!, 0.0)

    // 中身が同じ保存では版を作らない（場所の名前を直しただけでも）。
    database.placeDao().update(database.placeDao().getById(a)!!.copy(name = "八幡宮"))
    plans.savePlan(plans.loadPlan(planId)!!, null)
    assertEquals(1, database.planDao().getVersions(planId).size)

    plans.savePlan(plans.loadPlan(planId)!!.withTitleAndNote("鎌倉散歩", null), null)
    versions = database.planDao().getVersions(planId)
    assertEquals(2, versions.size)
    assertEquals("鎌倉散歩", PlanVersionCodec.decode(versions.last().json)!!.title)

    // 下書きは版にしない。
    plans.saveDraft(null, plans.loadPlan(planId)!!.withTitleAndNote("下書き", null))
    assertEquals(2, database.planDao().getVersions(planId).size)
  }

  @Test
  fun loadHistory_readsVersionsWithTheirPlaceNames_andStatusChanges() = runTest {
    val a = insertPlace("鶴岡八幡宮")
    val planId = plans.savePlan(newPlanDetail("鎌倉").withPlacesAdded(1, listOf(place(a))) { nextId-- }, null)
    // 後で場所の名前を直しても、版はその時の名前で読む（→ docs/specs/plans.md の「版を見る」）。
    database.placeDao().update(database.placeDao().getById(a)!!.copy(name = "八幡宮"))
    plans.savePlan(plans.loadPlan(planId)!!.withTitleAndNote("鎌倉散歩", null), null)
    plans.setPlanStatus(planId, PlanStatus.CANCELLED)

    val log = plans.loadHistory(planId)

    assertEquals(listOf("鎌倉", "鎌倉散歩"), log.versions.map { it.detail!!.plan.title })
    assertEquals("鶴岡八幡宮", log.versions.first().detail!!.items.single().place!!.name)
    assertEquals("八幡宮", log.versions.last().detail!!.items.single().place!!.name)
    assertEquals(PlanStatus.CANCELLED, log.statusChanges.single().status)
    assertEquals(PlanStatusReason.MANUAL, log.statusChanges.single().reason)
    assertTrue("無い計画は空", plans.loadHistory(planId + 100).versions.isEmpty())
  }

  @Test
  fun savingLongerDates_returnsToTraveling_andTheChangeIsTiedToThatVersion() = runTest {
    val planId = plans.savePlan(newPlanDetail("京都").withDates(today.minusDays(2), 1), null)
    plans.linkTrack(planId, insertTrack(today.minusDays(2)), PlanTrackSource.START)
    assertEquals(PlanStatus.DONE, statusOf(planId))

    plans.savePlan(plans.loadPlan(planId)!!.withDates(today.minusDays(2), 4), null)

    assertEquals(PlanStatus.TRAVELING, statusOf(planId))
    val change = database.planDao().getStatusChanges(planId).last()
    assertEquals(PlanStatusReason.DATES_CHANGED.name, change.reason)
    assertEquals(database.planDao().getVersions(planId).last().id, change.versionId)
  }

  @Test
  fun savingWithTracksToUnlink_unlinksThem_andReturnsToPlanning() = runTest {
    val planId = plans.savePlan(newPlanDetail("京都").withDates(today, 1), null)
    val track = insertTrack(today)
    plans.linkTrack(planId, track, PlanTrackSource.START)

    plans.savePlan(plans.loadPlan(planId)!!.withDates(today.plusDays(7), 1), null, setOf(track))

    assertTrue(database.planDao().getPlanTracks(planId).isEmpty())
    assertEquals(PlanStatus.PLANNING, statusOf(planId))
    assertEquals(PlanStatusReason.UNLINKED.name, database.planDao().getStatusChanges(planId).last().reason)
  }

  @Test
  fun deletingThePlan_andUndoing_restoresVersionsAndStatusChanges() = runTest {
    val planId = plans.savePlan(newPlanDetail("旅行").withDates(today, 1), null)
    plans.setPlanStatus(planId, PlanStatus.CANCELLED)
    val versions = database.planDao().getVersions(planId)
    val statusChanges = database.planDao().getStatusChanges(planId)

    plans.deletePlan(planId)
    assertTrue(database.planDao().getVersions(planId).isEmpty())
    assertTrue(database.planDao().getStatusChanges(planId).isEmpty())

    assertTrue(plans.undoDeletePlan())
    assertEquals(versions, database.planDao().getVersions(planId))
    assertEquals(statusChanges, database.planDao().getStatusChanges(planId))
    assertEquals(PlanStatus.CANCELLED, statusOf(planId))
  }

  @Test
  fun autoVersions_recordTheChangedContent_andCanBeRemovedOnUndo() = runTest {
    val a = insertPlace("A")
    val b = insertPlace("B")
    val planId = plans.savePlan(newPlanDetail("計画").withPlacesAdded(1, listOf(place(a), place(b))) { nextId-- }, null)

    database.placeDao().deleteById(a)
    val ids = history.recordAutoVersions(listOf(planId, planId), PlanVersionReason.PLACE_DELETED)

    val versions = database.planDao().getVersions(planId)
    assertEquals(1, ids.size)
    assertEquals(PlanVersionReason.PLACE_DELETED.name, versions.last().reason)
    assertEquals(listOf("B"), PlanVersionCodec.decode(versions.last().json)!!.items.map { it.placeName })
    assertTrue("中身が変わらなければ作らない", history.recordAutoVersions(listOf(planId), PlanVersionReason.PLACE_DELETED).isEmpty())

    history.deleteVersions(ids)
    assertEquals(1, database.planDao().getVersions(planId).size)
  }

  private fun setNow(day: LocalDate, hour: Int) {
    val instant = day.atTime(hour, 0).atZone(zone).toInstant()
    history.now = { instant }
  }

  private suspend fun statusOf(planId: Long): PlanStatus = PlanStatus.of(database.planDao().getPlan(planId)!!.status)

  private suspend fun changes(planId: Long) = database.planDao().getStatusChanges(planId).map { it.status to it.reason }

  private suspend fun summaryOf(planId: Long) = plans.observePlans().first().single { it.plan.id == planId }

  private suspend fun insertTrack(day: LocalDate, active: Boolean = false): Long {
    val start = Date.from(day.atTime(10, 0).atZone(zone).toInstant())
    return database.gpsTrackDao().insertTrack(
      GpsTrackEntity(startTime = start, endTime = if (active) null else Date(start.time + 3_600_000), isActive = active, createdAt = start, updatedAt = start),
    )
  }

  private suspend fun place(placeId: Long) = plans.observePlanPlaces().first()[placeId]!!

  private suspend fun insertPlace(name: String): Long = database.placeDao().insert(
    PlaceEntity(name = name, latitude = 35.0, longitude = 135.0, source = PlaceSource.USER.name, createdAt = Date(0), updatedAt = Date(0)),
  )
}
