package com.pathly.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.plan.PlanTrackSource
import com.pathly.domain.plan.withSavedChanges
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.PlanTrackLink
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.query.places
import com.pathly.domain.query.toContent
import com.pathly.domain.query.withContent
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.testing.newPlanDetail
import com.pathly.testing.uuid
import com.pathly.testing.withDates
import com.pathly.testing.withMemoAdded
import com.pathly.testing.withPlacesAdded
import com.pathly.testing.withTitle
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/** 計画の窓口を Room の実 DB で通す（保存・下書き・外部キー・CASCADE・元の id のままの戻し → adr/0050）。 */
@RunWith(AndroidJUnit4::class)
class PlanRepositoryIntegrationTest {

  private lateinit var database: PathlyDatabase
  private lateinit var repository: PlanTestWindow
  private lateinit var kit: PlaceAggregateTestKit
  private lateinit var history: PlanHistory
  private var nextId = -1L

  // 記録中の「立ち寄り中」（テストで差し替える）。
  private val liveStop = MutableStateFlow<StopView?>(null)
  private val recordingQueries = mockk<RecordingQueries>(relaxed = true).also { every { it.observeCurrentStop() } returns liveStop }

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    kit = PlaceAggregateTestKit(database, recordingQueries = recordingQueries)
    history = kit.planHistory
    repository = kit.planWindow
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun savePlan_createsThenUpdates_andRowsUseThePlaceNameAndAnchor() = runTest {
    val shrine = insertPlace(name = null, latitude = 35.0)
    database.googlePlaceDao().upsert(GooglePlaceEntity(shrine, "g-shrine", "鶴岡八幡宮", latitude = 36.0, longitude = 140.0))
    val temple = insertPlace(name = "長谷寺", latitude = 35.1)
    val draft = newPlanDetail("鎌倉")
      .withDates(null, 2)
      .withPlacesAdded(1, listOf(place(shrine), place(temple))) { uuid(nextId--) }
      .withMemoAdded(1, "昼食", 12 * 60, null, uuid(nextId--))
      .withPlacesAdded(2, listOf(place(shrine))) { uuid(nextId--) }

    val planId = repository.savePlan(draft, draftId = null)

    val saved = repository.loadPlan(planId)!!
    assertNull("日付なしで作れる", saved.plan.startDate)
    assertEquals(listOf("鶴岡八幡宮", "長谷寺", "昼食", "鶴岡八幡宮"), saved.items.map { it.label })
    assertEquals(listOf(1, 1, 1, 2), saved.items.map { it.dayIndex })
    assertEquals("座標は場所のアンカー（Google の座標ではない）", 35.0, saved.items[0].place!!.latitude, 0.0)
    assertEquals("同じ場所を 2 回入れてよい", 3, repository.observePlans().first().single().placeCount)

    // 後から日付を付けて保存し直す（行は入れ替わるが中身は同じ）。
    val updated = saved.withDates(LocalDate.of(2026, 11, 30), 2)
    assertEquals(planId, repository.savePlan(updated, draftId = null))
    val reloaded = repository.loadPlan(planId)!!
    assertEquals(LocalDate.of(2026, 11, 30), reloaded.plan.startDate)
    assertTrue(reloaded.toContent().sameAs(updated.toContent()))
  }

  @Test
  fun draftOfNewPlan_isListedAsDraft_andSavingRemovesTheDraft() = runTest {
    val a = insertPlace(name = "A")
    val draft = newPlanDetail("下書きの計画").withPlacesAdded(1, listOf(place(a))) { uuid(nextId--) }

    val draftId = repository.saveDraft(null, draft)

    val listed = repository.observePlans().first().single()
    assertEquals(Uuid.NIL, listed.plan.id)
    assertEquals(draftId, listed.draftId)
    assertEquals("下書きの計画", listed.plan.title)
    assertEquals(1, listed.placeCount)
    val loaded = repository.loadDraft(uuid(0), draftId)!!
    assertTrue(loaded.detail.toContent().sameAs(draft.toContent()))

    val planId = repository.savePlan(loaded.detail, draftId)

    val summary = repository.observePlans().first().single()
    assertEquals(planId, summary.plan.id)
    assertFalse("保存したら下書きは消える", summary.hasDraft)
  }

  @Test
  fun draftOfSavedPlan_isOnePerPlan_andShownInsteadOfTheSavedContent() = runTest {
    val planId = repository.savePlan(newPlanDetail("保存した名前"), null)
    val saved = repository.loadPlan(planId)!!

    val first = repository.saveDraft(null, saved.withTitle("下書きの名前"))
    val second = repository.saveDraft(null, saved.withTitle("下書きの名前 2"))

    assertEquals("計画ごとに下書きは 1 つ（上書き）", first, second)
    val summary = repository.observePlans().first().single()
    assertEquals("下書きの名前 2", summary.plan.title)
    assertEquals(first, summary.draftId)
    assertEquals("下書きの名前 2", repository.loadDraft(planId, null)!!.detail.plan.title)
    assertEquals("保存済みの中身は変わらない", "保存した名前", repository.loadPlan(planId)!!.plan.title)

    repository.deleteDraft(first)
    assertNull(repository.loadDraft(planId, null))
  }

  /**
   * 計画の詳細を開いたまま、ほかの画面で場所を消した・まとめた（→ docs/specs/plans.md の「計画で使っている場所」）。
   * 見張っている保存済みの中身が変わり、その分を当てた写しは保存でき、消した場所の行は戻らない。
   */
  @Test
  fun editingCopy_followsPlacesDeletedOrMergedOutside_andCanStillBeSaved() = runTest {
    val a = insertPlace(name = "A")
    val b = insertPlace(name = "B", latitude = 35.1)
    val c = insertPlace(name = "C", latitude = 35.2)
    val planId = repository.savePlan(newPlanDetail("計画").withPlacesAdded(1, listOf(place(a), place(b), place(c))) { uuid(nextId--) }, draftId = null)
    val opened = repository.observePlanDetail(planId).first()!!
    // 開いた後で名前を変えた（保存していない）。
    val editing = opened.withTitle("直した名前")

    kit.deletePlace.delete(a)
    kit.mergePlaces.merge(b, c)
    val after = repository.observePlanDetail(planId).first()!!
    val rebased = editing.plan.withContent(editing.toContent().withSavedChanges(opened.toContent(), after.toContent()), editing.places + after.places)
    repository.savePlan(rebased, draftId = null)

    val saved = repository.loadPlan(planId)!!
    assertEquals("直した名前", saved.plan.title)
    assertEquals("A の行は戻らず、B の行は C を指す", listOf(c, c), saved.items.map { it.place?.placeId })
  }

  @Test
  fun draftRowsOfDeletedPlaces_areDropped() = runTest {
    val a = insertPlace(name = "A")
    val b = insertPlace(name = "B", latitude = 35.1)
    val draftId = repository.saveDraft(null, newPlanDetail("計画").withPlacesAdded(1, listOf(place(a), place(b))) { uuid(nextId--) })

    database.placeDao().deleteById(a)

    assertEquals(listOf("B"), repository.loadDraft(uuid(0), draftId)!!.detail.items.map { it.label })
  }

  @Test
  fun deletePlan_cascadesRowsAndDraft_andUndoRestoresThem() = runTest {
    val a = insertPlace(name = "A")
    val planId = repository.savePlan(newPlanDetail("旅行").withPlacesAdded(1, listOf(place(a))) { uuid(nextId--) }, null)
    val before = repository.loadPlan(planId)!!
    val draftId = repository.saveDraft(null, before.withTitle("下書き"))

    repository.deletePlan(planId)

    assertNull(repository.loadPlan(planId))
    assertTrue(database.planDao().getItems(planId).isEmpty())
    assertNull("下書きも消える", database.planDao().getDraft(draftId))
    assertEquals("場所は残る", "A", database.placeDao().getById(a)!!.name)

    assertTrue(repository.undoDeletePlan())
    assertEquals(before, repository.loadPlan(planId))
    assertNotNull(database.planDao().getDraft(draftId))
    assertFalse("取り消しは 1 回だけ", repository.undoDeletePlan())
  }

  @Test
  fun linkedTracks_markVisited_andATrackBelongsToOnePlan() = runTest {
    val a = insertPlace(name = "A")
    val b = insertPlace(name = "B")
    val day = LocalDate.of(2026, 11, 30)
    val kamakura = repository.savePlan(newPlanDetail("鎌倉").withDates(day, 1).withPlacesAdded(1, listOf(place(a), place(b))) { uuid(nextId--) }, null)
    val enoshima = repository.savePlan(newPlanDetail("江ノ島").withDates(day, 1), null)
    val morning = insertTrack(day)
    val other = insertTrack(day.minusDays(10))
    insertStop(a, morning)
    insertStop(b, other)

    var summary = summaryOf("鎌倉")
    assertEquals("結び付けるまでは無い（日付で勝手に付かない）", 0, summary.linkedTrackCount)
    assertEquals(0, summary.visitedCount)

    repository.linkTrack(kamakura, morning, PlanTrackSource.START)
    repository.linkTrack(kamakura, other, PlanTrackSource.MANUAL)
    summary = summaryOf("鎌倉")
    assertEquals(2, summary.linkedTrackCount)
    assertEquals(2, summary.visitedCount)
    assertEquals(
      setOf(PlanTrackLink(morning, kamakura, PlanTrackSource.START), PlanTrackLink(other, kamakura, PlanTrackSource.MANUAL)),
      repository.observePlanTracks(kamakura).first().toSet(),
    )

    // 別の計画に結び付けると付け替わる（1 つの経路は 1 つの計画だけ）。
    repository.linkTrack(enoshima, morning, PlanTrackSource.MANUAL)
    assertEquals(listOf(other), repository.observePlanTracks(kamakura).first().map { it.trackId })
    assertEquals(1, summaryOf("江ノ島").linkedTrackCount)
    assertEquals("B だけ", 1, summaryOf("鎌倉").visitedCount)
    assertEquals(enoshima to "江ノ島", repository.observeTrackPlans().first()[morning])

    // 日付を変えても結び付きは勝手には変わらない（外すかは画面で聞く）。
    repository.savePlan(repository.loadPlan(kamakura)!!.withDates(day.plusDays(7), 1), null)
    assertEquals(1, summaryOf("鎌倉").linkedTrackCount)

    repository.unlinkTrack(kamakura, other)
    assertEquals(0, summaryOf("鎌倉").linkedTrackCount)
  }

  @Test
  fun draft_keepsTheTracksToUnlink() = runTest {
    val planId = repository.savePlan(newPlanDetail("鎌倉"), null)
    val detail = repository.loadPlan(planId)!!

    val draftId = repository.saveDraft(null, detail.withTitle("下書き"), setOf(uuid(3), uuid(1)))

    assertEquals(setOf(uuid(1), uuid(3)), repository.loadDraft(planId, draftId)!!.unlinkTrackIds)
    val plain = repository.saveDraft(draftId, detail)
    assertEquals("選んでいなければ空", emptySet<Uuid>(), repository.loadDraft(planId, plain)!!.unlinkTrackIds)
  }

  @Test
  fun turningOffTheCompletionPrompt_survivesSaving() = runTest {
    val planId = repository.savePlan(newPlanDetail("鎌倉"), null)
    assertFalse(repository.loadPlan(planId)!!.plan.completionPromptOff)

    repository.turnOffCompletionPrompt(planId)
    repository.savePlan(repository.loadPlan(planId)!!.withTitle("鎌倉散歩"), null)

    assertTrue("保存しても、もう聞かないのまま", repository.loadPlan(planId)!!.plan.completionPromptOff)
  }

  @Test
  fun draft_keepsTheTracksToLink() = runTest {
    val draftId = repository.saveDraft(null, newPlanDetail("鎌倉"), linkTrackIds = setOf(uuid(5), uuid(2)))

    val loaded = repository.loadDraft(uuid(0), draftId)!!
    assertEquals(setOf(uuid(2), uuid(5)), loaded.linkTrackIds)
    assertEquals(emptySet<Uuid>(), loaded.unlinkTrackIds)
  }

  @Test
  fun savePlan_linksByHand_movesFromAnotherPlan_andUnlinks() = runTest {
    val other = repository.savePlan(newPlanDetail("江ノ島"), null)
    val moved = insertTrack(LocalDate.of(2026, 11, 1))
    val fresh = insertTrack(LocalDate.of(2026, 11, 2))
    val dropped = insertTrack(LocalDate.of(2026, 11, 3))
    repository.linkTrack(other, moved, PlanTrackSource.START)
    val planId = repository.savePlan(newPlanDetail("鎌倉"), null)
    repository.linkTrack(planId, dropped, PlanTrackSource.START)

    // 新しい計画を保存するときにも結び付けられる。
    val created = repository.savePlan(newPlanDetail("新しい"), null, linkTrackIds = setOf(fresh))
    assertEquals(listOf(PlanTrackLink(fresh, created, PlanTrackSource.MANUAL)), repository.observePlanTracks(created).first())

    repository.savePlan(repository.loadPlan(planId)!!, null, unlinkTrackIds = setOf(dropped), linkTrackIds = setOf(moved))

    assertEquals("付け替えた経路は手の結び付き", listOf(PlanTrackLink(moved, planId, PlanTrackSource.MANUAL)), repository.observePlanTracks(planId).first())
    assertTrue("元の計画からは外れる", repository.observePlanTracks(other).first().isEmpty())
  }

  @Test
  fun savePlan_skipsDeletedTracks_andKeepsHowAnExistingLinkWasMade() = runTest {
    val planId = repository.savePlan(newPlanDetail("鎌倉"), null)
    val started = insertTrack(LocalDate.of(2026, 11, 1))
    repository.linkTrack(planId, started, PlanTrackSource.START)

    // 下書きの後で消された経路（無い id）と、もう記録の開始で結び付いた経路を結び付ける。
    repository.savePlan(repository.loadPlan(planId)!!, null, linkTrackIds = setOf(started, uuid(9_999)))

    assertEquals(listOf(PlanTrackLink(started, planId, PlanTrackSource.START)), repository.observePlanTracks(planId).first())
  }

  @Test
  fun stayingAtAPlace_onTheRecordingTrack_alreadyCountsAsVisited() = runTest {
    val a = insertPlace(name = "A")
    val day = LocalDate.now()
    val planId = repository.savePlan(newPlanDetail("今日").withDates(day, 1).withPlacesAdded(1, listOf(place(a))) { uuid(nextId--) }, null)
    val track = insertTrack(day, active = true)
    repository.linkTrack(planId, track, PlanTrackSource.START)
    assertEquals(0, repository.observePlans().first().single().visitedCount)

    // 立ち寄り中（まだ確定していない）でも「行った」。
    liveStop.value = StopView(uuid(1), PlaceView(a, "A", 35.0, 135.0, null, null, null, null, null, Date(0), Date(0)), track, Date(0), Date(1))
    assertEquals(1, repository.observePlans().first().single().visitedCount)

    // 立ち寄り中をやめれば外れる。
    liveStop.value = null
    assertEquals(0, repository.observePlans().first().single().visitedCount)
  }

  @Test
  fun loadPlansOn_areSavedPlansWhoseDatesCoverTheDay() = runTest {
    val day = LocalDate.of(2026, 11, 30)
    repository.savePlan(newPlanDetail("京都").withDates(day.minusDays(1), 3), null)
    repository.savePlan(newPlanDetail("嵐山").withDates(day, 1), null)
    repository.savePlan(newPlanDetail("翌週").withDates(day.plusDays(7), 1), null)
    repository.savePlan(newPlanDetail("日付なし"), null)
    repository.saveDraft(null, newPlanDetail("下書き").withDates(day, 1))

    assertEquals(setOf("京都", "嵐山"), repository.loadPlansOn(day).map { it.title }.toSet())
  }

  @Test
  fun recordingLinkedTrack_marksThePlanAsRecording() = runTest {
    val planId = repository.savePlan(newPlanDetail("今日").withDates(LocalDate.now(), 1), null)
    val track = insertTrack(LocalDate.now(), active = true)
    assertFalse(repository.observePlans().first().single().isRecording)

    repository.linkTrack(planId, track, PlanTrackSource.START)

    assertTrue(repository.observePlans().first().single().isRecording)
  }

  @Test
  fun deletingTrack_removesTheLink_andDeletingPlan_keepsTheTrack_andUndoRestoresTheLink() = runTest {
    val planId = repository.savePlan(newPlanDetail("旅行"), null)
    val kept = insertTrack(LocalDate.of(2026, 1, 1))
    val removed = insertTrack(LocalDate.of(2026, 1, 2))
    repository.linkTrack(planId, kept, PlanTrackSource.START)
    repository.linkTrack(planId, removed, PlanTrackSource.MANUAL)

    TrackEditUseCase(kit.unitOfWork, kit.tracks, kit.places, kit.allocation, kit.placeStops, kit.clock, kit.facilities, kit.photos).delete(removed)
    assertEquals("経路を消すと結び付きも外れる", listOf(kept), repository.observePlanTracks(planId).first().map { it.trackId })
    // 古い結び付きを持ったまま保存して、外部キーで落ちることがない。
    repository.savePlan(repository.loadPlan(planId)!!.withTitle("旅行2"), null)
    assertEquals(listOf(kept), repository.observePlanTracks(planId).first().map { it.trackId })

    repository.deletePlan(planId)
    assertTrue(database.planDao().getPlanTracks(planId).isEmpty())
    assertNotNull("計画を消しても経路は残る", database.gpsTrackDao().getTrackById(kept))

    assertTrue(repository.undoDeletePlan())
    assertEquals("取り消すと結び付きも戻る", listOf(PlanTrackLink(kept, planId, PlanTrackSource.START)), repository.observePlanTracks(planId).first())
  }

  @Test
  fun deletingALinkedTrackWithoutThePolicy_failsAtCommit() = runTest {
    // 結び付きを外すのはポリシーの役目。DB は書き換えず、外し忘れた道はコミットのときに外部キーの違反になって全部戻る（→ adr/0070）。
    val planId = repository.savePlan(newPlanDetail("旅行"), null)
    val track = insertTrack(LocalDate.of(2026, 1, 1))
    repository.linkTrack(planId, track, PlanTrackSource.START)

    val failed = runCatching { RoomTransactionRunner(database).run { database.trackAggregateDao().deleteTrack(track) } }

    assertTrue(failed.isFailure)
    assertFalse("トランザクションを開いたまま残さない", database.inTransaction())
    assertNotNull("経路は残る", database.gpsTrackDao().getTrackById(track))
    assertEquals(listOf(track), repository.observePlanTracks(planId).first().map { it.trackId })
    // 続く書き込みはふつうに入る。
    repository.savePlan(repository.loadPlan(planId)!!.withTitle("旅行2"), null)
    assertEquals("旅行2", repository.loadPlan(planId)!!.plan.title)
  }

  @Test
  fun anOrphanRowFromBefore_doesNotBlockLaterWrites() = runTest {
    // 前からある違反（古い書き出しの読み込みなど）は、このトランザクションで増えたものではないので止めない。
    val planId = repository.savePlan(newPlanDetail("旅行"), null)
    val track = insertTrack(LocalDate.of(2026, 1, 1))
    repository.linkTrack(planId, track, PlanTrackSource.START)
    database.openHelper.writableDatabase.apply {
      execSQL("PRAGMA foreign_keys = OFF")
      execSQL("DELETE FROM gps_tracks WHERE id = '$track'")
      execSQL("PRAGMA foreign_keys = ON")
    }

    repository.savePlan(repository.loadPlan(planId)!!.withTitle("旅行2"), null)

    assertEquals("旅行2", repository.loadPlan(planId)!!.plan.title)
  }

  @Test
  fun deletingAPlanWithoutItsDraft_failsAtCommit() = runTest {
    // 下書きは別の集約。計画を消すアプリケーションサービスが一緒に消す。消し忘れた道は外部キーの違反になる。
    val planId = repository.savePlan(newPlanDetail("旅行"), null)
    val draftId = repository.saveDraft(null, repository.loadPlan(planId)!!.withTitle("下書き"))

    val failed = runCatching { RoomTransactionRunner(database).run { database.planDao().deletePlan(planId) } }

    assertTrue(failed.isFailure)
    assertNotNull("計画は残る", repository.loadPlan(planId))
    assertNotNull("下書きも残る", database.planDao().getDraft(draftId))
  }

  @Test
  fun undoingThePlanDeletion_afterItsTrackWasDeleted_failsWithoutChangingAnything() = runTest {
    // 取り消しはポリシーを走らせないので、消えた経路への結び付きは戻せない。戻せなかったら何も戻さない（画面は「戻せなかった」）。
    val planId = repository.savePlan(newPlanDetail("旅行"), null)
    val track = insertTrack(LocalDate.of(2026, 1, 1))
    repository.linkTrack(planId, track, PlanTrackSource.START)
    repository.deletePlan(planId)
    TrackEditUseCase(kit.unitOfWork, kit.tracks, kit.places, kit.allocation, kit.placeStops, kit.clock, kit.facilities, kit.photos).delete(track)

    assertFalse(repository.undoDeletePlan())
    assertNull(repository.loadPlan(planId))
  }

  // ---- 場所を使っている計画（→ docs/specs/plans.md の「計画で使っている場所」） ----

  private suspend fun plansUsing(placeId: Uuid) = kit.planQueries.observePlansUsingPlace(placeId).first().associate { it.summary.plan.title to it.days }

  @Test
  fun plansUsingPlace_countsEachPlanOnce_withItsDays() = runTest {
    val a = insertPlace("A")
    val b = insertPlace("B")
    val trip = newPlanDetail("京都").withDates(LocalDate.of(2026, 11, 29), 3)
      .withPlacesAdded(3, listOf(place(a))) { uuid(nextId--) }
      .withPlacesAdded(1, listOf(place(a), place(b), place(a))) { uuid(nextId--) }
    val planId = repository.savePlan(trip, null)
    repository.savePlan(newPlanDetail("別の計画").withPlacesAdded(1, listOf(place(b))) { uuid(nextId--) }, null)

    assertEquals(mapOf("京都" to listOf(1, 3)), plansUsing(a))
    assertEquals(mapOf("京都" to listOf(1), "別の計画" to listOf(1)), plansUsing(b))

    // 外して保存すると消える。
    repository.savePlan(repository.loadPlan(planId)!!.let { d -> d.copy(items = d.items.filter { it.place?.placeId != a }) }, null)
    assertEquals(emptyMap<String, List<Int>>(), plansUsing(a))
  }

  @Test
  fun plansUsingPlace_looksAtDraftsToo() = runTest {
    val a = insertPlace("A")
    val b = insertPlace("B")
    val planId = repository.savePlan(newPlanDetail("鎌倉").withDates(null, 2).withPlacesAdded(2, listOf(place(a))) { uuid(nextId--) }, null)
    val saved = repository.loadPlan(planId)!!

    // 下書きで外して別の場所を入れた: 保存するまで、外した場所も使っている（消すと保存済みの行が消える）。
    repository.saveDraft(null, saved.copy(items = emptyList()).withTitle("鎌倉（下書き）").withPlacesAdded(1, listOf(place(b))) { uuid(nextId--) })
    assertEquals(mapOf("鎌倉（下書き）" to listOf(2)), plansUsing(a))
    assertEquals(mapOf("鎌倉（下書き）" to listOf(1)), plansUsing(b))

    // 一度も保存していない計画の下書きも入れる。
    val draftId = repository.saveDraft(null, newPlanDetail("新しい計画").withPlacesAdded(1, listOf(place(a))) { uuid(nextId--) })
    val unsaved = kit.planQueries.observePlansUsingPlace(a).first().single { !it.summary.plan.isSaved }
    assertEquals(draftId, unsaved.summary.draftId)
  }

  private suspend fun summaryOf(title: String) = repository.observePlans().first().single { it.plan.title == title }

  private suspend fun insertTrack(day: LocalDate, active: Boolean = false): Uuid {
    val start = Date.from(day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant())
    return GpsTrackEntity(startTime = start, endTime = if (active) null else Date(start.time + 3_600_000), isActive = active, createdAt = start, updatedAt = start).also { database.gpsTrackDao().insertTrack(it) }.id
  }

  private suspend fun insertStop(placeId: Uuid, trackId: Uuid) {
    database.stopDao().insert(StopEntity(placeId = placeId, trackId = trackId, arrivalTime = Date(0), departureTime = Date(1)))
  }

  private suspend fun place(placeId: Uuid) = repository.observePlanPlaces().first()[placeId]!!

  private suspend fun insertPlace(name: String?, latitude: Double = 35.0): Uuid = PlaceEntity(
    name = name,
    latitude = latitude,
    longitude = 135.0,
    source = PlaceSource.USER.name,
    createdAt = Date(0),
    updatedAt = Date(0),
  ).also { database.placeAggregateDao().insertPlace(it) }.id
}
