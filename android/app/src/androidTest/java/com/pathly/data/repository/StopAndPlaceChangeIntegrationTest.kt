package com.pathly.data.repository

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.data.local.entity.GooglePlaceEntity
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.PlaceEntity
import com.pathly.data.local.entity.PlaceResolutionEntity
import com.pathly.data.local.entity.PlanEntity
import com.pathly.data.local.entity.PlanItemEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.local.entity.TrackPhotoEntity
import com.pathly.data.local.entity.VisitedPlaceEntity
import com.pathly.data.local.entity.WishlistEntity
import com.pathly.data.local.entity.WishlistFulfillmentEntity
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceSource
import com.pathly.domain.place.Priority
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.plan.PlanVersionReason
import com.pathly.domain.policy.PlanHistoryProjection
import com.pathly.domain.policy.PlanItemsOfPlacePolicy
import com.pathly.domain.policy.Policy
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.VisitDate
import com.pathly.domain.shared.newUuid
import com.pathly.domain.usecase.AddManualStopUseCase
import com.pathly.domain.usecase.DeletePlaceUseCase
import com.pathly.domain.usecase.MergePlacesUseCase
import com.pathly.domain.usecase.NewStop
import com.pathly.domain.usecase.NewStopPlace
import com.pathly.domain.usecase.StopEditUseCase
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.domain.usecase.StopPlaceTarget
import com.pathly.domain.usecase.TrackEdit
import com.pathly.domain.usecase.TrackEditUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 立ち寄り・場所の「取り消しのある変更」を、Room の実 DB で通す。
 *
 * ユニットテストは DAO がモックなので、外部キー（stops → places は NO_ACTION）・
 * CASCADE（places → google_places / place_resolutions / wishlist / visited_places）・
 * 元の ID のままの再挿入までは見ていない。ここではそれを見る。
 *
 * どの操作も Places API を呼ばない経路だけを通す（名前解決・施設検索の部品は組み立てるだけ）。
 */
@RunWith(AndroidJUnit4::class)
class StopAndPlaceChangeIntegrationTest {

  private lateinit var database: PathlyDatabase
  private lateinit var stopEdit: StopEditUseCase
  private lateinit var addManualStop: AddManualStopUseCase
  private lateinit var trackEdit: TrackEditUseCase

  /** 最後の立ち寄りの変更の取り消しの札（画面が持つのと同じ）。 */
  private var lastUndo: UndoToken? = null
  private lateinit var kit: PlaceAggregateTestKit

  private var trackId = Uuid.NIL

  @Before
  fun setup() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    // インメモリでも Room は外部キーを有効にして開く（本番と同じ制約で通す）。
    database = Room.inMemoryDatabaseBuilder(context, PathlyDatabase::class.java)
      .allowMainThreadQueries()
      .build()

    // 本番と同じく、窓口どうしで 1 つのロックと状態を共有する（→ adr/0049）。
    kit = PlaceAggregateTestKit(database)
    stopEdit = StopEditUseCase(kit.unitOfWork, kit.tracks, kit.places, kit.allocation, kit.clock, kit.facilities)
    addManualStop = AddManualStopUseCase(kit.placeQueries, kit.unitOfWork, kit.tracks, kit.places, kit.allocation, kit.clock, kit.facilities)
    trackEdit = TrackEditUseCase(kit.unitOfWork, kit.tracks, kit.places, kit.allocation, kit.placeStops, kit.clock, kit.facilities, kit.photos)

    trackId = GpsTrackEntity(
      startTime = Date(BASE),
      endTime = Date(BASE + 3 * HOUR),
      isActive = false,
      createdAt = Date(BASE),
      updatedAt = Date(BASE),
    ).also { database.gpsTrackDao().insertTrack(it) }.id
  }

  @After
  fun tearDown() {
    database.close()
  }

  // ---- 統合 ----

  @Test
  fun mergeStops_keepsEarliestStop_coversWholePeriod_andJoinsNotes() = runTest {
    val placeId = insertPlace(PlaceSource.DETECTED)
    val first = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE, note = "前半")
    val second = insertStop(placeId, arrival = BASE + 15 * MINUTE, departure = BASE + 30 * MINUTE, note = null)
    val third = insertStop(placeId, arrival = BASE + 40 * MINUTE, departure = BASE + 50 * MINUTE, note = "  後半  ")

    // 渡す順は到着順でなくてよい（残すのは到着が最も早い 1 件）。
    val result = mergeStops(listOf(third, first, second))

    assertNotNull(result)
    assertEquals(first, result!!.survivingStopId)
    assertEquals(3, result.mergedCount)

    val stops = database.stopDao().getByTrack(trackId)
    assertEquals("残るのは 1 件", 1, stops.size)
    val merged = stops.single()
    assertEquals(first, merged.id)
    assertEquals(placeId, merged.placeId)
    assertEquals("到着は最も早いもの", BASE, merged.arrivalTime.time)
    assertEquals("出発は最も遅いもの", BASE + 50 * MINUTE, merged.departureTime.time)
    assertEquals("メモは到着順に連結（空は飛ばし、前後の空白は落とす）", "前半\n後半", merged.note)
    assertNotNull("場所は残った 1 件が参照し続けるので残る", database.placeDao().getById(placeId))
  }

  @Test
  fun undoMerge_restoresAllStopsWithOriginalIdsAndContents() = runTest {
    val placeId = insertPlace(PlaceSource.DETECTED)
    val first = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE, note = "前半")
    val second = insertStop(placeId, arrival = BASE + 15 * MINUTE, departure = BASE + 30 * MINUTE, note = "後半")
    val before = database.stopDao().getByTrack(trackId).sortedBy { it.id }

    mergeStops(listOf(first, second))
    assertTrue(undoLastStopChange())

    val after = database.stopDao().getByTrack(trackId).sortedBy { it.id }
    assertEquals("統合前と行ごとに一致する（ID・期間・メモ・作成日時）", before, after)
    assertFalse("取り消しは 1 回だけ", undoLastStopChange())
  }

  @Test
  fun mergeStops_ofDifferentPlaces_isRefusedAndChangesNothing() = runTest {
    val placeA = insertPlace(PlaceSource.DETECTED)
    val placeB = insertPlace(PlaceSource.DETECTED, latitude = LAT + 0.01)
    val a = insertStop(placeA, arrival = BASE, departure = BASE + 10 * MINUTE)
    val b = insertStop(placeB, arrival = BASE + 20 * MINUTE, departure = BASE + 30 * MINUTE)
    val before = database.stopDao().getByTrack(trackId).sortedBy { it.id }

    assertNull(mergeStops(listOf(a, b)))

    assertEquals(before, database.stopDao().getByTrack(trackId).sortedBy { it.id })
  }

  @Test
  fun mergeStops_ofDifferentTracks_isRefusedAndChangesNothing() = runTest {
    val otherTrackId = GpsTrackEntity(
      startTime = Date(BASE + 4 * HOUR),
      endTime = Date(BASE + 5 * HOUR),
      isActive = false,
      createdAt = Date(BASE),
      updatedAt = Date(BASE),
    ).also { database.gpsTrackDao().insertTrack(it) }.id
    val placeId = insertPlace(PlaceSource.DETECTED)
    val a = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE)
    val b = insertStop(placeId, arrival = BASE + 4 * HOUR, departure = BASE + 4 * HOUR + 10 * MINUTE, track = otherTrackId)

    assertNull(mergeStops(listOf(a, b)))

    assertEquals("どちらの経路の立ち寄りも残る", listOf(a), database.stopDao().getByTrack(trackId).map { it.id })
    assertEquals(listOf(b), database.stopDao().getByTrack(otherTrackId).map { it.id })
  }

  @Test
  fun mergeStops_movesPhotosToSurvivor_andUndoMovesThemBack() = runTest {
    val placeId = insertPlace(PlaceSource.DETECTED)
    val first = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE)
    val second = insertStop(placeId, arrival = BASE + 15 * MINUTE, departure = BASE + 30 * MINUTE)
    database.trackPhotoDao().insert(listOf(TrackPhotoEntity(newUuid(), trackId, second, Date(BASE), "hash")))

    mergeStops(listOf(first, second))
    assertEquals(first, database.trackPhotoDao().ofTracks(listOf(trackId)).single().stopId)

    assertTrue(undoLastStopChange())
    assertEquals(second, database.trackPhotoDao().ofTracks(listOf(trackId)).single().stopId)
  }

  // ---- 滞在期間の編集 ----

  @Test
  fun updateStopDuration_savesValidPeriod_andIgnoresInvalidOnes() = runTest {
    val placeId = insertPlace(PlaceSource.DETECTED)
    val stopId = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE)

    stopEdit.changePeriod(trackId, stopId, Date(BASE + 5 * MINUTE), Date(BASE + 25 * MINUTE))
    stopOf(stopId).let {
      assertEquals(BASE + 5 * MINUTE, it.arrivalTime.time)
      assertEquals(BASE + 25 * MINUTE, it.departureTime.time)
    }

    // 逆転は書かない（直前の正しい期間のまま）。
    stopEdit.changePeriod(trackId, stopId, Date(BASE + 30 * MINUTE), Date(BASE + 20 * MINUTE))
    stopOf(stopId).let {
      assertEquals(BASE + 5 * MINUTE, it.arrivalTime.time)
      assertEquals(BASE + 25 * MINUTE, it.departureTime.time)
    }

    // 到着と出発が同じ時刻（押してすぐ離れた）は書ける（→ docs/specs/stops.md）。
    stopEdit.changePeriod(trackId, stopId, Date(BASE + 30 * MINUTE), Date(BASE + 30 * MINUTE))
    stopOf(stopId).let {
      assertEquals(BASE + 30 * MINUTE, it.arrivalTime.time)
      assertEquals(BASE + 30 * MINUTE, it.departureTime.time)
    }
  }

  // ---- 立ち寄りの削除 ----

  @Test
  fun deleteStops_recyclesOrphanedDetectedPlace_andUndoRestoresEverything() = runTest {
    val detected = insertPlace(PlaceSource.DETECTED)
    database.googlePlaceDao().upsert(GooglePlaceEntity(detected, "g-detected", "カフェ", "東京都"))
    database.placeResolutionDao().upsert(PlaceResolutionEntity(detected, Date(BASE)))
    val stopId = insertStop(detected, arrival = BASE, departure = BASE + 10 * MINUTE, note = "メモ")
    val placeBefore = database.placeDao().getById(detected)
    val googleBefore = database.googlePlaceDao().getByPlace(detected)
    val resolutionBefore = database.placeResolutionDao().getByPlace(detected)
    val stopBefore = stopOf(stopId)

    val result = deleteStops(listOf(stopId))

    assertEquals(1, result.stopsDeleted)
    assertNull("参照の無くなった検出由来の場所は回収される", database.placeDao().getById(detected))
    assertNull("Google 情報は CASCADE で消える", database.googlePlaceDao().getByPlace(detected))
    assertNull("解決記録は CASCADE で消える", database.placeResolutionDao().getByPlace(detected))

    assertTrue(undoLastStopChange())

    assertEquals("場所は元の ID・中身で戻る", placeBefore, database.placeDao().getById(detected))
    assertEquals(googleBefore, database.googlePlaceDao().getByPlace(detected))
    assertEquals(resolutionBefore, database.placeResolutionDao().getByPlace(detected))
    assertEquals("立ち寄りは元の ID・中身で戻る", stopBefore, stopOf(stopId))
  }

  @Test
  fun deleteStops_keepsUserPlaces_andPlacesStillReferencedOrWishlisted() = runTest {
    val user = insertPlace(PlaceSource.USER)
    val shared = insertPlace(PlaceSource.DETECTED, latitude = LAT + 0.01)
    val wished = insertPlace(PlaceSource.DETECTED, latitude = LAT + 0.02)
    database.wishlistDao().insert(WishlistEntity(placeId = wished, priority = 1))
    val s1 = insertStop(user, arrival = BASE, departure = BASE + MINUTE)
    val s2 = insertStop(shared, arrival = BASE + 2 * MINUTE, departure = BASE + 3 * MINUTE)
    insertStop(shared, arrival = BASE + 4 * MINUTE, departure = BASE + 5 * MINUTE) // 残る訪問
    val s3 = insertStop(wished, arrival = BASE + 6 * MINUTE, departure = BASE + 7 * MINUTE)
    val stopsBefore = database.stopDao().getByTrack(trackId).sortedBy { it.id }

    val result = deleteStops(listOf(s1, s2, s3))

    assertEquals(3, result.stopsDeleted)
    assertNotNull("ユーザーが作った場所は残る", database.placeDao().getById(user))
    assertNotNull("ほかの訪問が残る場所は残る", database.placeDao().getById(shared))
    assertNotNull("行きたいの場所は残る", database.placeDao().getById(wished))
    assertNotNull("行きたいは巻き込まれない", database.wishlistDao().getByPlaceId(wished))

    // 場所を 1 つも消していなくても、取り消しで立ち寄りは元の ID・中身で戻る。
    assertTrue(undoLastStopChange())
    assertEquals(stopsBefore, database.stopDao().getByTrack(trackId).sortedBy { it.id })
  }

  // ---- 計画で使っている場所（→ adr/0050） ----

  @Test
  fun deleteStops_keepsDetectedPlaceUsedByPlan() = runTest {
    val planned = insertPlace(PlaceSource.DETECTED)
    val planId = plan(planned)
    val stopId = insertStop(planned, arrival = BASE, departure = BASE + MINUTE)

    deleteStops(listOf(stopId))

    assertNotNull("計画の場所は自動では消えない", database.placeDao().getById(planned))
    assertEquals(1, database.planDao().getItems(planId).size)
  }

  @Test
  fun mergePlaces_repointsPlanRows_andUndoBringsThemBack() = runTest {
    val holder = insertPlace(PlaceSource.USER, name = "残る方")
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    val planId = plan(dup)

    assertTrue(mergePlaces(dup, holder))
    assertEquals("計画の行は残る方へ付け替わる", holder, database.planDao().getItems(planId).single().placeId)

    assertTrue(undoPlaceChange())
    assertEquals(dup, database.planDao().getItems(planId).single().placeId)
  }

  @Test
  fun mergePlaces_withoutTheStopRepointPolicy_rollsEverythingBackOnTheForeignKey() = runTest {
    // 立ち寄りの付け替えが漏れたら、確認を遅らせた外部キー（stops.placeId）がコミットで止め、何も残さない。
    val holder = insertPlace(PlaceSource.USER, name = "残る方", note = "残る方のメモ")
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001, note = "消える方のメモ")
    val stopId = insertStop(dup, arrival = BASE, departure = BASE + 10 * MINUTE)
    val planId = plan(dup)
    val broken = UnitOfWork(
      kit.session,
      RoomTransactionRunner(database),
      linkedSetOf<Policy>(kit.reconcileWishesPolicy, PlanItemsOfPlacePolicy(kit.plans, kit.planLinks, kit.clock), PlanHistoryProjection(kit.planHistory)),
      kit.outbox,
    )
    val merge = MergePlacesUseCase(broken, kit.places, kit.planLinks, kit.clock)

    val error = runCatching { merge.merge(dup, holder) }.exceptionOrNull()

    assertTrue("外部キー違反で止まる: $error", error is SQLiteConstraintException)
    assertNotNull("消える方は残る", database.placeDao().getById(dup))
    assertEquals("残る方も書かれない", "残る方のメモ", database.placeDao().getById(holder)!!.note)
    assertEquals("立ち寄りはそのまま", dup, stopOf(stopId).placeId)
    assertEquals("ポリシーが付け替えた計画の行も戻る", dup, database.planDao().getItems(planId).single().placeId)
    assertTrue("版も残らない", database.planDao().getVersions(planId).isEmpty())
  }

  @Test
  fun deletePlace_withoutThePlanItemsPolicy_isRefusedAndRollsBack() = runTest {
    // 計画の行を消し忘れたら、場所の Repository と外部キー（plan_items.placeId）が止める。
    val placeId = insertPlace(PlaceSource.USER, name = "消す場所")
    val planId = plan(placeId)
    val broken = UnitOfWork(kit.session, RoomTransactionRunner(database), linkedSetOf<Policy>(PlanHistoryProjection(kit.planHistory)), kit.outbox)

    val error = runCatching { DeletePlaceUseCase(broken, kit.places, kit.placeStops, kit.recordingQueries).delete(placeId) }.exceptionOrNull()

    assertNotNull("消せずに止まる", error)
    assertNotNull(database.placeDao().getById(placeId))
    assertEquals(1, database.planDao().getItems(planId).size)
  }

  @Test
  fun deletePlace_removesItsPlanRows_andUndoRestoresThem() = runTest {
    val placeId = insertPlace(PlaceSource.USER, name = "消す場所")
    val planId = plan(placeId)
    val rowsBefore = database.planDao().getItems(planId)
    assertEquals("消す前に「N 件の計画」を数えられる", 1, kit.planQueries.observePlansUsingPlace(placeId).first().size)

    deletePlace(placeId)
    assertTrue("場所の行はポリシーが消す", database.planDao().getItems(planId).isEmpty())
    assertNotNull("計画は残る", database.planDao().getPlan(planId))
    assertEquals("消した理由付きの版が残る", listOf(PlanVersionReason.PLACE_DELETED.name), database.planDao().getVersions(planId).map { it.reason })

    assertTrue(undoPlaceChange())
    assertEquals(rowsBefore, database.planDao().getItems(planId))
    assertTrue("取り消すと版も消える", database.planDao().getVersions(planId).isEmpty())
  }

  // ---- 行きたいの終わり（→ adr/0036） ----

  @Test
  fun stopAfterWish_fulfillsWish_movesItToHistory() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE, priority = 2)

    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))

    assertNull("行ったら行きたいは終わる", database.wishlistDao().getByPlaceId(placeId))
    val history = database.wishlistFulfillmentDao().getByPlaceId(placeId).single()
    assertEquals(2, history.priority)
    assertEquals("入れた日時", BASE, history.wishedAt.time)
    assertEquals("行った日時は立ち寄りの到着", BASE + HOUR, history.fulfilledAt?.time)
    val item = kit.placeQueries.observePlace(placeId).first()!!
    assertEquals(1, item.fulfilledWishCount)
    assertEquals(BASE + HOUR, item.lastFulfilledAt?.time)
    assertEquals(WishlistFlag.FULFILLED, item.wishlistFlag)
  }

  @Test
  fun stopBeforeWish_doesNotFulfillWish() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    // 過去の経路の立ち寄りから行きたいに入れた（入れた日時の方が後）。
    wish(placeId, at = BASE + 3 * HOUR)

    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))

    assertNotNull("入れる前の立ち寄りでは終わらない", database.wishlistDao().getByPlaceId(placeId))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(placeId))
    assertEquals(WishlistFlag.ACTIVE, kit.placeQueries.observePlace(placeId).first()!!.wishlistFlag)
  }

  @Test
  fun wishAgainAfterVisit_countsEachFulfilledWish() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))
    // 行った後に入れ直して、また行く。
    wish(placeId, at = BASE + 5 * HOUR)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + 6 * HOUR), Date(BASE + 7 * HOUR))

    val item = kit.placeQueries.observePlace(placeId).first()!!
    assertEquals(2, item.fulfilledWishCount)
    assertEquals("最後に行った日時", BASE + 6 * HOUR, item.lastFulfilledAt?.time)
    assertNull(database.wishlistDao().getByPlaceId(placeId))
  }

  @Test
  fun reassignStopToWishedPlace_fulfillsWish() = runTest {
    val detected = insertPlace(PlaceSource.DETECTED)
    database.placeResolutionDao().upsert(PlaceResolutionEntity(detected, Date(BASE)))
    val wished = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    database.googlePlaceDao().upsert(GooglePlaceEntity(wished, "g-wished", "本屋"))
    wish(wished, at = BASE)
    val stopId = insertStop(detected, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)

    stopEdit.reassign(trackId, stopId, StopPlaceChoice.Facility(PickedFacility.Confirmed("g-wished", "本屋"), LAT + 0.001, LNG))

    assertNull("付け替えた先の行きたいは、入れた後の立ち寄りになったので終わる", database.wishlistDao().getByPlaceId(wished))
    assertEquals(1, database.wishlistFulfillmentDao().countByPlace(wished))
  }

  @Test
  fun moveArrivalAfterWish_fulfillsWish() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    val stopId = insertStop(placeId, arrival = BASE, departure = BASE + 2 * HOUR)
    wish(placeId, at = BASE + HOUR)

    stopEdit.changePeriod(trackId, stopId, Date(BASE + HOUR + MINUTE), Date(BASE + 2 * HOUR))

    assertNull("到着を入れた後へずらすと終わる", database.wishlistDao().getByPlaceId(placeId))
    assertEquals(BASE + HOUR + MINUTE, database.wishlistFulfillmentDao().getByPlaceId(placeId).single().fulfilledAt?.time)
  }

  // ---- 終わらせた立ち寄りを失った行きたいを戻す（→ adr/0065・docs/specs/places.md の「終わらせた立ち寄りが無くなったら戻る」） ----

  @Test
  fun deleteStops_restoresWishEndedByTheStop_keepsPlace_andUndoEndsItAgain() = runTest {
    val placeId = insertPlace(PlaceSource.DETECTED)
    wish(placeId, at = BASE, priority = 2)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))
    val stopId = database.stopDao().getByTrack(trackId).single().id
    assertEquals(stopId, database.wishlistFulfillmentDao().getByPlaceId(placeId).single().stopId)

    deleteStops(listOf(stopId))

    assertEquals("履歴は消える", 0, database.wishlistFulfillmentDao().countByPlace(placeId))
    val restored = database.wishlistDao().getByPlaceId(placeId)!!
    assertEquals("優先度は履歴から", 2, restored.priority)
    assertEquals("入れた日時は履歴から", BASE, restored.createdAt.time)
    assertNotNull("行きたいに戻った場所は自動では消さない", database.placeDao().getById(placeId))

    assertTrue(undoLastStopChange())

    assertNull("取り消すと、戻った立ち寄りでまた終わる", database.wishlistDao().getByPlaceId(placeId))
    assertEquals(stopId, database.wishlistFulfillmentDao().getByPlaceId(placeId).single().stopId)
  }

  @Test
  fun deleteStops_whenAnotherStopAfterWishRemains_staysFulfilledByIt() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    val first = insertStop(placeId, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)
    val second = insertStop(placeId, arrival = BASE + 3 * HOUR, departure = BASE + 4 * HOUR)
    reconcileWishes()
    assertEquals(first, database.wishlistFulfillmentDao().getByPlaceId(placeId).single().stopId)

    deleteStops(listOf(first))

    assertNull("ほかの立ち寄りが残っていれば行ったのまま", database.wishlistDao().getByPlaceId(placeId))
    val history = database.wishlistFulfillmentDao().getByPlaceId(placeId).single()
    assertEquals("残った立ち寄りで終わり直す", second, history.stopId)
    assertEquals(BASE + 3 * HOUR, history.fulfilledAt?.time)
  }

  @Test
  fun reassignStopAwayFromWishedPlace_restoresWish() = runTest {
    val wished = insertPlace(PlaceSource.USER)
    wish(wished, at = BASE)
    val stopId = insertStop(wished, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)
    reconcileWishes()
    val other = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    database.googlePlaceDao().upsert(GooglePlaceEntity(other, "g-other", "本屋"))

    stopEdit.reassign(trackId, stopId, StopPlaceChoice.Facility(PickedFacility.Confirmed("g-other", "本屋"), LAT + 0.001, LNG))

    assertNotNull("誤検知の立ち寄りを付け替えると、行きたいに戻る", database.wishlistDao().getByPlaceId(wished))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(wished))
  }

  @Test
  fun moveArrivalBeforeWish_restoresWish() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE + HOUR)
    val stopId = insertStop(placeId, arrival = BASE + 2 * HOUR, departure = BASE + 3 * HOUR)
    reconcileWishes()
    assertNull(database.wishlistDao().getByPlaceId(placeId))

    stopEdit.changePeriod(trackId, stopId, Date(BASE), Date(BASE + 3 * HOUR))

    assertNotNull("到着を入れる前へずらすと、行きたいに戻る", database.wishlistDao().getByPlaceId(placeId))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(placeId))
  }

  @Test
  fun deleteStops_whenWishedAgain_deletesOnlyTheHistory() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE, priority = 2)
    val stopId = insertStop(placeId, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)
    reconcileWishes()
    // 行った後に入れ直した。
    wish(placeId, at = BASE + 5 * HOUR, priority = 0)

    deleteStops(listOf(stopId))

    assertEquals("履歴だけ消える", 0, database.wishlistFulfillmentDao().countByPlace(placeId))
    val current = database.wishlistDao().getByPlaceId(placeId)!!
    assertEquals("いまの行きたいはそのまま", 0, current.priority)
    assertEquals(BASE + 5 * HOUR, current.createdAt.time)
  }

  @Test
  fun deleteStops_whenTwoVisitsAreLost_restoresOnlyTheLastWish() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE, priority = 0)
    val first = insertStop(placeId, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)
    reconcileWishes()
    wish(placeId, at = BASE + 3 * HOUR, priority = 2)
    val second = insertStop(placeId, arrival = BASE + 4 * HOUR, departure = BASE + 5 * HOUR)
    reconcileWishes()
    assertEquals(2, database.wishlistFulfillmentDao().countByPlace(placeId))

    deleteStops(listOf(first, second))

    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(placeId))
    val restored = database.wishlistDao().getByPlaceId(placeId)!!
    assertEquals("最後の回を戻す", 2, restored.priority)
    assertEquals(BASE + 3 * HOUR, restored.createdAt.time)
  }

  @Test
  fun undoDeleteStops_whenWishedAgain_bringsTheHistoryBack() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    val stopId = insertStop(placeId, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)
    reconcileWishes()
    wish(placeId, at = BASE + 5 * HOUR)
    deleteStops(listOf(stopId))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(placeId))

    assertTrue(undoLastStopChange())

    assertEquals("消した履歴も戻る", stopId, database.wishlistFulfillmentDao().getByPlaceId(placeId).single().stopId)
    assertEquals("いまの行きたいはそのまま", BASE + 5 * HOUR, database.wishlistDao().getByPlaceId(placeId)!!.createdAt.time)
  }

  @Test
  fun mergeStops_keepsVisitEndedByAbsorbedStop_evenWhenWishedAgain() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    val later = insertStop(placeId, arrival = BASE + 2 * HOUR, departure = BASE + 3 * HOUR)
    reconcileWishes()
    // 同じ経路の、もっと早い同じ場所の立ち寄り（あとから足した）。まとめると、こちらが残る。
    val earlier = insertStop(placeId, arrival = BASE + HOUR, departure = BASE + HOUR + 10 * MINUTE)
    wish(placeId, at = BASE + 5 * HOUR)
    insertStop(placeId, arrival = BASE + 6 * HOUR, departure = BASE + 7 * HOUR)
    reconcileWishes()
    assertEquals(2, database.wishlistFulfillmentDao().countByPlace(placeId))

    mergeStops(listOf(earlier, later))

    val history = database.wishlistFulfillmentDao().getByPlaceId(placeId)
    assertEquals("まとめても訪問は残るので、回数は減らない", 2, history.size)
    assertTrue("残った立ち寄りを指す", history.any { it.stopId == earlier })

    assertTrue(undoLastStopChange())

    assertTrue("取り消すと元の立ち寄りを指す", database.wishlistFulfillmentDao().getByPlaceId(placeId).any { it.stopId == later })
  }

  @Test
  fun undoMergePlaces_afterAStopChange_isNoLongerPossible_andKeepsTheLaterChange() = runTest {
    // 取り消しは直前の 1 件だけ（→ docs/designs/domain-model.md の「取り消し」）。まとめた後に立ち寄りを消したら、
    // まとめはもう戻せない（立ち寄りを消したことを、まとめの前の姿で上書きしない）。
    val holder = insertPlace(PlaceSource.USER, name = "カフェ")
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    wish(dup, at = BASE - HOUR)
    val stopId = insertStop(dup, arrival = BASE, departure = BASE + 10 * MINUTE)
    reconcileWishes()
    assertTrue(mergePlaces(dup, holder))
    deleteStops(listOf(stopId))

    assertFalse(undoPlaceChange())

    assertNull("まとめたまま", database.placeDao().getById(dup))
    assertTrue("消した立ち寄りは消えたまま", database.stopDao().getByTrack(trackId).isEmpty())
    assertNotNull("終わらせた立ち寄りが無くなったので、残る方の行きたいに戻る", database.wishlistDao().getByPlaceId(holder))
  }

  @Test
  fun deleteStops_keepsUnrecordedVisits() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    assertTrue(fulfillWithoutRecord(placeId, Priority.MEDIUM, BASE))
    val stopId = insertStop(placeId, arrival = BASE + HOUR, departure = BASE + 2 * HOUR)

    deleteStops(listOf(stopId))

    val history = database.wishlistFulfillmentDao().getByPlaceId(placeId).single()
    assertEquals("記録なしで行った回は立ち寄りと関係なく残る", WishFulfillmentSource.UNRECORDED.name, history.source)
    assertNull(database.wishlistDao().getByPlaceId(placeId))
  }

  // ---- 立ち寄りを選んで行った（→ docs/specs/places.md の「行ったで終える」・adr/0082） ----

  @Test
  fun chooseStopBeforeWish_staysFulfilled_andLeadsToItsTrack() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    trackEdit.rename(trackId, "浦安ドライブ")
    // 入れる前の立ち寄り。入れた後の立ち寄りではないので、自動では終わらない。
    val stopId = insertStop(placeId, arrival = BASE - DAY, departure = BASE - DAY + HOUR)
    wish(placeId, at = BASE)
    reconcileWishes()
    assertNotNull(database.wishlistDao().getByPlaceId(placeId))

    assertTrue(fulfillAtChosenStop(placeId, stopId))
    // 立ち寄りが変わった後の見直しを通しても、入れる前の立ち寄りだからと戻らない。
    reconcileWishes()

    assertNull("選んだ立ち寄りで終わったまま", database.wishlistDao().getByPlaceId(placeId))
    val history = kit.placeQueries.observeWishHistory(placeId).first().single()
    assertEquals(WishFulfillmentSource.CHOSEN_STOP, history.source)
    assertEquals(stopId, history.stopId)
    assertEquals("履歴から経路へ辿れる", trackId, history.trackId)
    assertEquals("浦安ドライブ", history.trackName)
    assertEquals(Date(BASE - DAY), history.fulfilledAt)
  }

  @Test
  fun deleteChosenStop_restoresWish() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    val stopId = insertStop(placeId, arrival = BASE - DAY, departure = BASE - DAY + HOUR)
    wish(placeId, at = BASE)
    assertTrue(fulfillAtChosenStop(placeId, stopId))

    deleteStops(listOf(stopId))

    assertNotNull("選んだ立ち寄りを消すと、行きたいに戻る", database.wishlistDao().getByPlaceId(placeId))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(placeId))
  }

  @Test
  fun reassignChosenStopAway_restoresWish() = runTest {
    val wished = insertPlace(PlaceSource.USER)
    val stopId = insertStop(wished, arrival = BASE - DAY, departure = BASE - DAY + HOUR)
    wish(wished, at = BASE)
    assertTrue(fulfillAtChosenStop(wished, stopId))
    val other = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    database.googlePlaceDao().upsert(GooglePlaceEntity(other, "g-other", "本屋"))

    stopEdit.reassign(trackId, stopId, StopPlaceChoice.Facility(PickedFacility.Confirmed("g-other", "本屋"), LAT + 0.001, LNG))

    assertNotNull("選んだ立ち寄りをほかの場所へ付け替えると、行きたいに戻る", database.wishlistDao().getByPlaceId(wished))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(wished))
  }

  @Test
  fun deleteTrack_restoresWishEndedByItsStop() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))
    assertEquals(1, database.wishlistFulfillmentDao().countByPlace(placeId))
    trackEdit.delete(trackId)

    assertNotNull("経路ごと消すと、行きたいに戻る", database.wishlistDao().getByPlaceId(placeId))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(placeId))
  }

  @Test
  fun wishHistory_listsVisitsNewestFirst_withTheirTracks_andUndatedLast() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    trackEdit.rename(trackId, "日本橋さんぽ")
    // 記録なし・日付なし → 記録なし・日付あり → 立ち寄りで終わる、の順に行った。
    wish(placeId, at = BASE - 30 * DAY)
    fulfillWithoutRecord(placeId, Priority.MEDIUM, null)
    wish(placeId, at = BASE - 20 * DAY)
    fulfillWithoutRecord(placeId, Priority.MEDIUM, BASE - 10 * DAY)
    wish(placeId, at = BASE)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))

    val history = kit.placeQueries.observeWishHistory(placeId).first()

    assertEquals(3, history.size)
    assertEquals(WishFulfillmentSource.STOP, history[0].source)
    assertEquals("立ち寄りで終わった回は経路を辿れる", trackId, history[0].trackId)
    assertEquals("日本橋さんぽ", history[0].trackName)
    assertEquals(BASE + HOUR, history[0].fulfilledAt?.time)
    assertEquals(WishFulfillmentSource.UNRECORDED, history[1].source)
    assertNull(history[1].trackId)
    assertEquals(startOfDay(BASE - 10 * DAY), history[1].fulfilledAt?.time)
    assertNull("前の回より前に入れた行きたいの、日付の分からない回は下", history[2].fulfilledAt)
  }

  @Test
  fun wishHistory_putsUndatedVisitAtItsWishedAt_aboveEarlierVisits() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    // 日付ありで行った → そのあと行きたいに入れ直し、いつ行ったか覚えていない回を日付なしで残した。
    wish(placeId, at = BASE - 30 * DAY)
    fulfillWithoutRecord(placeId, Priority.MEDIUM, BASE - 20 * DAY)
    wish(placeId, at = BASE - 10 * DAY)
    fulfillWithoutRecord(placeId, Priority.MEDIUM, null)

    val history = kit.placeQueries.observeWishHistory(placeId).first()

    assertEquals(2, history.size)
    assertNull("行ったのは入れた日より後なので、前の回より上に出る", history[0].fulfilledAt)
    assertEquals(startOfDay(BASE - 20 * DAY), history[1].fulfilledAt?.time)
  }

  // ---- 記録なしで行った（→ adr/0064・docs/specs/places.md の「行ったで終える」） ----

  @Test
  fun fulfillWithoutStop_movesWishToHistory_withChosenDate_andMarksVisited() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE, priority = 0)
    // 入れた日より前の日も選べる（使い始める前から行きたかった場所）。
    val visitedOn = BASE - 30 * DAY

    fulfillWithoutRecord(placeId, Priority.HIGH, visitedOn)

    assertNull("行きたいは外れる", database.wishlistDao().getByPlaceId(placeId))
    val history = database.wishlistFulfillmentDao().getByPlaceId(placeId).single()
    assertEquals("優先度は渡したもの（編集で直した値）", 2, history.priority)
    assertEquals("入れた日時はその行きたいのもの", BASE, history.wishedAt.time)
    assertEquals("行った日は選んだ日（その日の始まり）", startOfDay(visitedOn), history.fulfilledAt?.time)
    assertNotNull("立ち寄りの無い場所は訪問済みの印も付く", database.visitedPlaceDao().getByPlaceId(placeId))
    val item = kit.placeQueries.observePlace(placeId).first()!!
    assertEquals(1, item.fulfilledWishCount)
    assertEquals(startOfDay(visitedOn), item.lastFulfilledAt?.time)
    assertEquals(WishlistFlag.FULFILLED, item.wishlistFlag)
  }

  @Test
  fun fulfillWithoutStop_withoutDate_keepsNullDate_andLastDateComesFromDatedOnes() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))
    wish(placeId, at = BASE + 5 * HOUR)

    fulfillWithoutRecord(placeId, Priority.MEDIUM, null)

    val histories = database.wishlistFulfillmentDao().getByPlaceId(placeId)
    assertEquals("回数に入る", 2, histories.size)
    assertEquals("日付が分からない回は日付なしで残る", 1, histories.count { it.fulfilledAt == null })
    val item = kit.placeQueries.observePlace(placeId).first()!!
    assertEquals(2, item.fulfilledWishCount)
    assertEquals("最後に行った日は日付のある回から", BASE + HOUR, item.lastFulfilledAt?.time)
  }

  @Test
  fun fulfillWithoutStop_onlyUndatedVisit_hasNoLastDate() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)

    fulfillWithoutRecord(placeId, Priority.MEDIUM, null)

    val item = kit.placeQueries.observePlace(placeId).first()!!
    assertEquals(1, item.fulfilledWishCount)
    assertNull(item.lastFulfilledAt)
  }

  @Test
  fun fulfillWithoutStop_placeWithStops_doesNotAddVisitedMark() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    // 入れる前の立ち寄りだけがある（行きたいは終わっていない）。
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))
    wish(placeId, at = BASE + 3 * HOUR)

    fulfillWithoutRecord(placeId, Priority.MEDIUM, BASE + 4 * HOUR)

    assertEquals(1, database.wishlistFulfillmentDao().countByPlace(placeId))
    assertNull("立ち寄りで訪問済みなので印は付けない", database.visitedPlaceDao().getByPlaceId(placeId))
  }

  @Test
  fun removeFromWishlist_isNotCountedAsVisit_unlikeFulfillWithoutStop() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)

    removeWish(placeId)

    assertEquals("旗を外す（行かずにやめた）は履歴に残らない", 0, database.wishlistFulfillmentDao().countByPlace(placeId))
    assertNull(database.visitedPlaceDao().getByPlaceId(placeId))
    assertEquals(WishlistFlag.NONE, kit.placeQueries.observePlace(placeId).first()!!.wishlistFlag)
  }

  @Test
  fun fulfillWithoutStop_alreadyEndedWish_doesNothing() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    wish(placeId, at = BASE)
    addManualStop.addForExistingPlace(trackId, placeId, Date(BASE + HOUR), Date(BASE + 2 * HOUR))

    // 保存の前に、立ち寄りの記録で先に終わっていた。
    assertFalse(fulfillWithoutRecord(placeId, Priority.MEDIUM, BASE))

    assertEquals("二重に数えない", 1, database.wishlistFulfillmentDao().countByPlace(placeId))
  }

  @Test
  fun deletePlace_undoRestoresWishHistory() = runTest {
    val placeId = insertPlace(PlaceSource.USER)
    database.wishlistFulfillmentDao().insertAll(
      listOf(
        WishlistFulfillmentEntity(
          placeId = placeId,
          priority = 1,
          wishedAt = Date(BASE),
          fulfilledAt = Date(BASE + HOUR),
          source = WishFulfillmentSource.UNRECORDED.name,
        ),
      ),
    )
    val before = database.wishlistFulfillmentDao().getByPlaceId(placeId)

    deletePlace(placeId)
    assertEquals("場所を消すと履歴も消える", 0, database.wishlistFulfillmentDao().countByPlace(placeId))
    assertTrue(undoPlaceChange())

    assertEquals(before, database.wishlistFulfillmentDao().getByPlaceId(placeId))
  }

  // ---- 場所の削除 ----

  @Test
  fun deletePlace_cascadesChildren_andUndoRestoresWithOriginalIds() = runTest {
    val placeId = insertPlace(PlaceSource.USER, name = "お気に入り", note = "場所のメモ")
    database.googlePlaceDao().upsert(GooglePlaceEntity(placeId, "g-place", "パン屋", "京都府"))
    database.placeResolutionDao().upsert(PlaceResolutionEntity(placeId, Date(BASE)))
    database.wishlistDao().insert(WishlistEntity(placeId = placeId, priority = 2, createdAt = Date(BASE), updatedAt = Date(BASE)))
    database.visitedPlaceDao().insert(VisitedPlaceEntity(placeId = placeId, markedAt = Date(BASE)))
    val placeBefore = database.placeDao().getById(placeId)
    val googleBefore = database.googlePlaceDao().getByPlace(placeId)
    val resolutionBefore = database.placeResolutionDao().getByPlace(placeId)
    val wishlistBefore = database.wishlistDao().getByPlaceId(placeId)
    val visitedBefore = database.visitedPlaceDao().getByPlaceId(placeId)

    deletePlace(placeId)

    assertNull(database.placeDao().getById(placeId))
    assertNull("Google 情報は CASCADE で消える", database.googlePlaceDao().getByPlace(placeId))
    assertNull("解決記録は CASCADE で消える", database.placeResolutionDao().getByPlace(placeId))
    assertNull("行きたいは CASCADE で消える", database.wishlistDao().getByPlaceId(placeId))
    assertNull("訪問済みは CASCADE で消える", database.visitedPlaceDao().getByPlaceId(placeId))

    assertTrue(undoPlaceChange())

    assertEquals(placeBefore, database.placeDao().getById(placeId))
    assertEquals(googleBefore, database.googlePlaceDao().getByPlace(placeId))
    assertEquals(resolutionBefore, database.placeResolutionDao().getByPlace(placeId))
    assertEquals("行きたいは元の ID で戻る", wishlistBefore, database.wishlistDao().getByPlaceId(placeId))
    // 訪問済みの印は集約では日時だけを持つので、行は作り直す（行の id はどこからも指されない）。
    assertEquals("訪問済みの印は同じ日時で戻る", visitedBefore?.markedAt, database.visitedPlaceDao().getByPlaceId(placeId)?.markedAt)
    assertFalse("取り消しは 1 回だけ", undoPlaceChange())
  }

  @Test
  fun deletePlace_withStops_isRefused_andTheForeignKeyAlsoBlocksIt() = runTest {
    // 立ち寄りのある場所は消させない（画面では削除を非活性にしている）。手順が断り、手順を通らない削除も
    // stops → places の外部キー（確認を遅らせた NO ACTION）が、トランザクションのコミットの前の確かめ（RoomTransactionRunner）で止め、
    // 立ち寄りを宙に浮かせない。
    val placeId = insertPlace(PlaceSource.USER)
    val stopId = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE)

    assertEquals(DeletePlaceUseCase.Result.HasStops, deletePlace(placeId))
    val error = runCatching { RoomTransactionRunner(database).run { database.placeDao().deleteById(placeId) } }.exceptionOrNull()

    assertTrue("外部キー違反で止まる: $error", error is SQLiteConstraintException)
    assertNotNull("場所は残る", database.placeDao().getById(placeId))
    assertEquals("立ち寄りは残る", placeId, stopOf(stopId).placeId)
  }

  // ---- 立ち寄りの場所の付け替え ----

  @Test
  fun reassignStopPlace_toExistingFacility_recyclesOrphanedDetectedPlace() = runTest {
    val detected = insertPlace(PlaceSource.DETECTED)
    database.placeResolutionDao().upsert(PlaceResolutionEntity(detected, Date(BASE)))
    val target = insertPlace(PlaceSource.DETECTED, latitude = LAT + 0.001)
    database.googlePlaceDao().upsert(GooglePlaceEntity(target, "g-target", "本屋"))
    val stopId = insertStop(detected, arrival = BASE, departure = BASE + 10 * MINUTE)

    stopEdit.reassign(trackId, stopId, StopPlaceChoice.Facility(PickedFacility.Confirmed("g-target", "本屋"), LAT + 0.001, LNG))

    assertEquals("同じ施設を持つ既存の場所へ付け替わる", target, stopOf(stopId).placeId)
    assertNull("参照の無くなった検出由来の場所は回収される", database.placeDao().getById(detected))
    assertNull("その子も CASCADE で消える", database.placeResolutionDao().getByPlace(detected))
    assertEquals(
      "選んだ施設の場所はユーザーが触ったので USER に上がる",
      PlaceSource.USER.name,
      database.placeDao().getById(target)!!.source,
    )
  }

  @Test
  fun reassignStopPlace_withCustomName_createsUserPlace_andKeepsOldUserPlace() = runTest {
    val oldUser = insertPlace(PlaceSource.USER)
    val stopId = insertStop(oldUser, arrival = BASE, departure = BASE + 10 * MINUTE)

    stopEdit.reassign(trackId, stopId, StopPlaceChoice.New("  友人の家  "))

    val newPlaceId = stopOf(stopId).placeId
    val newPlace = database.placeDao().getById(newPlaceId)!!
    assertNotEquals("新しい場所へ付け替わる", oldUser, newPlaceId)
    assertEquals("友人の家", newPlace.name)
    assertEquals(PlaceSource.USER.name, newPlace.source)
    assertEquals("元の場所の座標で作る", LAT, newPlace.latitude, 0.0)
    assertNotNull("ユーザーが作った元の場所は、参照が無くなっても残る", database.placeDao().getById(oldUser))
  }

  // ---- 同じ施設の場所をまとめる・別のまま残す（→ adr/0037） ----

  @Test
  fun mergePlaces_followsTheRules_andUndoRestoresBothPlacesWithOriginalIds() = runTest {
    // 残る方（施設を持っている）: 名前・メモ・低い優先度の行きたい。
    val holder = insertPlace(PlaceSource.DETECTED, name = "清瀧神社（自分）", note = "残る方のメモ")
    database.googlePlaceDao().upsert(GooglePlaceEntity(holder, "gp-same", "清瀧神社"))
    database.placeResolutionDao().upsert(PlaceResolutionEntity(holder, Date(BASE)))
    wish(holder, at = BASE + 2 * HOUR, priority = 0)
    // まとめられる方: 名前なし・メモ・高い優先度の行きたい・訪問済みの印・行きたいの履歴・立ち寄り。
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001, note = "消える方のメモ")
    database.placeResolutionDao().upsert(PlaceResolutionEntity(dup, Date(BASE), sameFacilityGooglePlaceId = "gp-same"))
    wish(dup, at = BASE + 2 * HOUR, priority = 2)
    database.visitedPlaceDao().insert(VisitedPlaceEntity(placeId = dup, markedAt = Date(BASE)))
    val dupStop = insertStop(dup, arrival = BASE, departure = BASE + 10 * MINUTE)
    database.wishlistFulfillmentDao().insertAll(
      listOf(
        WishlistFulfillmentEntity(placeId = dup, priority = 1, wishedAt = Date(BASE - HOUR), fulfilledAt = Date(BASE), stopId = dupStop),
      ),
    )
    val holderStop = insertStop(holder, arrival = BASE + 20 * MINUTE, departure = BASE + 30 * MINUTE)

    assertTrue(mergePlaces(dup, holder))

    assertNull("まとめられた方は消える", database.placeDao().getById(dup))
    assertEquals("立ち寄りは残る方へ付け替わる", holder, stopOf(dupStop).placeId)
    assertEquals(holder, stopOf(holderStop).placeId)
    val merged = database.placeDao().getById(holder)!!
    assertEquals("名前は残る方を優先", "清瀧神社（自分）", merged.name)
    assertEquals("メモは両方をつなげる（残る方が先）", "残る方のメモ\n消える方のメモ", merged.note)
    assertEquals("どちらかが自分で作った場所なら USER", PlaceSource.USER.name, merged.source)
    val mergedWish = database.wishlistDao().getByPlaceId(holder)!!
    assertEquals("優先度は高い方", 2, mergedWish.priority)
    assertNotNull("訪問済みの印はどちらかにあれば付く", database.visitedPlaceDao().getByPlaceId(holder))
    assertEquals("行きたいの履歴は残る方へ移る", 1, database.wishlistFulfillmentDao().countByPlace(holder))
    assertEquals("施設は残る方が持ち続ける", holder, database.googlePlaceDao().getPlaceIdByGoogleId("gp-same"))

    assertTrue(undoPlaceChange())

    val restoredDup = database.placeDao().getById(dup)!!
    assertEquals("消える方のメモ", restoredDup.note)
    assertEquals(PlaceSource.USER.name, restoredDup.source)
    assertEquals("立ち寄りは元の場所へ戻る", dup, stopOf(dupStop).placeId)
    assertEquals(holder, stopOf(holderStop).placeId)
    val restoredHolder = database.placeDao().getById(holder)!!
    assertEquals("残る方のメモ", restoredHolder.note)
    assertEquals(PlaceSource.DETECTED.name, restoredHolder.source)
    assertEquals(0, database.wishlistDao().getByPlaceId(holder)!!.priority)
    assertEquals(2, database.wishlistDao().getByPlaceId(dup)!!.priority)
    assertNull("残る方に訪問済みの印は無かった", database.visitedPlaceDao().getByPlaceId(holder))
    assertNotNull(database.visitedPlaceDao().getByPlaceId(dup))
    assertEquals(0, database.wishlistFulfillmentDao().countByPlace(holder))
    assertEquals(1, database.wishlistFulfillmentDao().countByPlace(dup))
    assertEquals(
      "確認待ちの記録も戻る",
      "gp-same",
      database.placeResolutionDao().getByPlace(dup)!!.sameFacilityGooglePlaceId,
    )
    assertFalse("取り消しは 1 回だけ", undoPlaceChange())
  }

  @Test
  fun mergePlaces_endsHoldersWishByMovedStop_andUndoBringsTheWishBack() = runTest {
    // 残る方の行きたいは、入れた後の立ち寄りが付け替わってくると「行った」で終わる（→ adr/0036）。
    val holder = insertPlace(PlaceSource.USER, name = "カフェ")
    database.googlePlaceDao().upsert(GooglePlaceEntity(holder, "gp-cafe", "カフェ"))
    wish(holder, at = BASE - HOUR)
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    insertStop(dup, arrival = BASE, departure = BASE + 10 * MINUTE)

    assertTrue(mergePlaces(dup, holder))

    assertNull("行った行きたいは終わる", database.wishlistDao().getByPlaceId(holder))
    val history = database.wishlistFulfillmentDao().getByPlaceId(holder).single()
    assertEquals("行った日時は付け替わった立ち寄りの到着", BASE, history.fulfilledAt?.time)

    assertTrue(undoPlaceChange())

    assertNotNull("取り消すと行きたいに戻る", database.wishlistDao().getByPlaceId(holder))
    assertEquals("まとめで増えた履歴は消える", 0, database.wishlistFulfillmentDao().countByPlace(holder))
  }

  @Test
  fun mergePlaces_movesFacilityWhenOnlyTheMergedPlaceHasIt() = runTest {
    val into = insertPlace(PlaceSource.USER, name = "自宅前")
    val from = insertPlace(PlaceSource.DETECTED, latitude = LAT + 0.001)
    database.googlePlaceDao().upsert(GooglePlaceEntity(from, "gp-park", "公園"))
    database.placeResolutionDao().upsert(PlaceResolutionEntity(from, Date(BASE)))

    assertTrue(mergePlaces(from, into))

    assertEquals("施設情報は残る方へ移る", into, database.googlePlaceDao().getPlaceIdByGoogleId("gp-park"))
    assertNotNull("解決記録も付く（自動の名前付けで問い合わせ直さない）", database.placeResolutionDao().getByPlace(into))

    assertTrue(undoPlaceChange())

    assertEquals(from, database.googlePlaceDao().getPlaceIdByGoogleId("gp-park"))
    assertNull(database.placeResolutionDao().getByPlace(into))
  }

  @Test
  fun mergePlaces_whenBothHaveFacilities_keepsTheRemainingOnes_andUndoBringsBothBack() = runTest {
    // 手でまとめる（#86）: 別の施設を持つ場所どうしでもまとめられる。施設は 1 つの場所にしか持てないので、
    // まとめられる方の施設情報は外れる。
    val into = insertPlace(PlaceSource.USER, name = "駐車場")
    database.googlePlaceDao().upsert(GooglePlaceEntity(into, "gp-parking", "第一駐車場"))
    val from = insertPlace(PlaceSource.DETECTED, latitude = LAT + 0.001)
    database.googlePlaceDao().upsert(GooglePlaceEntity(from, "gp-gate", "北門"))
    val stop = insertStop(from, arrival = BASE, departure = BASE + 10 * MINUTE)

    assertTrue(mergePlaces(from, into))

    assertEquals(into, stopOf(stop).placeId)
    assertEquals("残る方の施設はそのまま", into, database.googlePlaceDao().getPlaceIdByGoogleId("gp-parking"))
    assertNull("まとめられた方の施設情報は外れる", database.googlePlaceDao().getPlaceIdByGoogleId("gp-gate"))

    assertTrue(undoPlaceChange())

    assertEquals(from, stopOf(stop).placeId)
    assertEquals(into, database.googlePlaceDao().getPlaceIdByGoogleId("gp-parking"))
    assertEquals("取り消すと施設情報も戻る", from, database.googlePlaceDao().getPlaceIdByGoogleId("gp-gate"))
  }

  @Test
  fun sameFacilityPending_isNotCountedAsUnresolved_andKeepSeparateEndsIt() = runTest {
    val holder = insertPlace(PlaceSource.USER, name = "神社")
    database.googlePlaceDao().upsert(GooglePlaceEntity(holder, "gp-same", "清瀧神社"))
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001, name = "裏の入口")
    database.placeResolutionDao().upsert(PlaceResolutionEntity(dup, Date(BASE), sameFacilityGooglePlaceId = "gp-same"))
    insertStop(dup, arrival = BASE, departure = BASE + 10 * MINUTE)

    // 確認待ちは「未取得」に数えず、「場所を取得」でも問い合わせ直さない。
    assertEquals(0, kit.placeQueries.observeUnresolvedCountForTrack(trackId).first())
    assertTrue(database.placeDao().getPlacesWithoutGoogleIdForTrack(trackId).isEmpty())
    val pending = kit.placeQueries.observeSameFacilityPending(trackId).first().single()
    assertEquals(dup, pending.placeId)
    assertEquals("裏の入口", pending.placeName)
    assertEquals(holder, pending.other.placeId)
    assertEquals("神社", pending.other.name)
    // 場所詳細にも相手が出る。
    assertEquals(holder, kit.placeQueries.observePlace(dup).first()!!.sameFacility!!.placeId)
    assertNull(kit.placeQueries.observePlace(holder).first()!!.sameFacility)

    keepSeparate(dup)

    assertTrue("決めたら確認待ちから外れる", kit.placeQueries.observeSameFacilityPending(trackId).first().isEmpty())
    assertNull(kit.placeQueries.observePlace(dup).first()!!.sameFacility)
    assertEquals("別のまま残した場所も「未取得」に数えない", 0, kit.placeQueries.observeUnresolvedCountForTrack(trackId).first())
  }

  @Test
  fun sameFacilityPending_whenTheOtherPlaceIsGone_countsAsUnresolvedAgain() = runTest {
    // 相手（立ち寄りの無い登録だけの場所）を消すと施設が空くので、また「場所を取得」で問い合わせられる。
    val holder = insertPlace(PlaceSource.USER, name = "神社")
    database.googlePlaceDao().upsert(GooglePlaceEntity(holder, "gp-same", "清瀧神社"))
    val dup = insertPlace(PlaceSource.USER, latitude = LAT + 0.001)
    database.placeResolutionDao().upsert(PlaceResolutionEntity(dup, Date(BASE), sameFacilityGooglePlaceId = "gp-same"))
    insertStop(dup, arrival = BASE, departure = BASE + 10 * MINUTE)

    deletePlace(holder)

    assertTrue(kit.placeQueries.observeSameFacilityPending(trackId).first().isEmpty())
    assertEquals(1, kit.placeQueries.observeUnresolvedCountForTrack(trackId).first())
  }

  // ---- helpers ----

  // ---- 経路詳細で溜めた編集の保存（→ adr/0081） ----

  @Test
  fun saveEdits_whenOneEditFails_writesNothing() = runTest {
    // 名前・消す・地図で指して足す（新しい場所を作る）のあとに、書き込みで失敗する（ほかの経路の立ち寄りと同じ id で足す）。どれも入らない。
    val otherTrackId = GpsTrackEntity(
      startTime = Date(BASE + 4 * HOUR),
      endTime = Date(BASE + 5 * HOUR),
      isActive = false,
      createdAt = Date(BASE),
      updatedAt = Date(BASE),
    ).also { database.gpsTrackDao().insertTrack(it) }.id
    val placeId = insertPlace(PlaceSource.DETECTED)
    val first = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE)
    val second = insertStop(placeId, arrival = BASE + 20 * MINUTE, departure = BASE + 30 * MINUTE)
    val taken = insertStop(placeId, arrival = BASE + 4 * HOUR, departure = BASE + 4 * HOUR + 10 * MINUTE, track = otherTrackId)
    val placesBefore = database.placeDao().getAll().size

    val failure = runCatching {
      trackEdit.saveEdits(
        trackId,
        listOf(
          TrackEdit.Rename("鎌倉"),
          TrackEdit.RemoveStops(setOf(StopId(first))),
          TrackEdit.AddStops(
            listOf(NewStop(StopId.new(), StayPeriod.of(Date(BASE + 40 * MINUTE), Date(BASE + 50 * MINUTE)), NewStopPlace.manual(LAT + 0.01, LNG, "公園", null, pointedOnMap = true))),
          ),
          TrackEdit.AddStops(listOf(NewStop(StopId(taken), StayPeriod.of(Date(BASE + 60 * MINUTE), Date(BASE + 70 * MINUTE)), NewStopPlace.Existing(PlaceId(placeId))))),
        ),
      )
    }.exceptionOrNull()

    assertNotNull(failure)
    assertNull(database.gpsTrackDao().getTrackById(trackId)?.name)
    assertEquals(setOf(first, second), database.stopDao().getByTrack(trackId).map { it.id }.toSet())
    assertEquals("作りかけた場所も残らない", placesBefore, database.placeDao().getAll().size)
  }

  @Test
  fun saveEdits_writesAllEditsTogether() = runTest {
    val placeId = insertPlace(PlaceSource.DETECTED)
    val first = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE, note = "前半")
    val second = insertStop(placeId, arrival = BASE + 20 * MINUTE, departure = BASE + 30 * MINUTE, note = "後半")
    val added = StopId.new()

    trackEdit.saveEdits(
      trackId,
      listOf(
        TrackEdit.Rename("鎌倉"),
        TrackEdit.MergeStops(setOf(StopId(first), StopId(second))),
        TrackEdit.AddStops(
          listOf(NewStop(added, StayPeriod.of(Date(BASE + 40 * MINUTE), Date(BASE + 50 * MINUTE)), NewStopPlace.manual(LAT + 0.01, LNG, "公園", null, pointedOnMap = true))),
        ),
        TrackEdit.EditStopNote(added, Note.of("ひと休み")),
      ),
    )

    assertEquals("鎌倉", database.gpsTrackDao().getTrackById(trackId)?.name)
    val stops = database.stopDao().getByTrack(trackId).associateBy { it.id }
    assertEquals(setOf(first, added.value), stops.keys)
    assertEquals("前半\n後半", stops.getValue(first).note)
    assertEquals("ひと休み", stops.getValue(added.value).note)
    assertEquals("公園", database.placeDao().getById(stops.getValue(added.value).placeId)?.name)
  }

  @Test
  fun saveEdits_wishAndNameFromTheRow_areWritten_andKeepThePlaceWhenItsStopIsRemoved() = runTest {
    // 行の旗と名前を直してから、その立ち寄りを消した。旗を付けた場所は、検出の場所でも回収されずに残る。
    val placeId = insertPlace(PlaceSource.DETECTED)
    val stop = insertStop(placeId, arrival = BASE, departure = BASE + 10 * MINUTE)
    val target = StopPlaceTarget.Registered(PlaceId(placeId))

    trackEdit.saveEdits(
      trackId,
      listOf(TrackEdit.ChangeWish(target, true), TrackEdit.RenamePlace(target, PlaceName.of("また来る店")), TrackEdit.RemoveStops(setOf(StopId(stop)))),
    )

    assertTrue(database.stopDao().getByTrack(trackId).isEmpty())
    val place = kit.placeQueries.observeRegisteredPlaces().first().single { it.placeId == placeId }
    assertEquals("また来る店", place.name)
    assertTrue(place.isWishlisted)
  }

  private suspend fun insertPlace(
    source: PlaceSource,
    latitude: Double = LAT,
    name: String? = null,
    note: String? = null,
  ): Uuid = PlaceEntity(
    name = name,
    latitude = latitude,
    longitude = LNG,
    note = note,
    source = source.name,
    createdAt = Date(BASE),
    updatedAt = Date(BASE),
  ).also { database.placeAggregateDao().insertPlace(it) }.id

  private suspend fun insertStop(placeId: Uuid, arrival: Long, departure: Long, note: String? = null, track: Uuid = trackId): Uuid = StopEntity(
    placeId = placeId,
    trackId = track,
    arrivalTime = Date(arrival),
    departureTime = Date(departure),
    note = note,
    createdAt = Date(BASE),
  ).also { database.stopDao().insert(it) }.id

  private suspend fun mergeStops(stopIds: List<Uuid>) = stopEdit.merge(trackId, stopIds)?.also { lastUndo = it.undoToken }?.result

  private suspend fun deleteStops(stopIds: List<Uuid>) = stopEdit.delete(trackId, stopIds).also { lastUndo = it.undoToken }.result

  private suspend fun undoLastStopChange(): Boolean = lastUndo?.let { stopEdit.undo(it) } ?: false

  private suspend fun reconcileWishes() {
    val all = database.placeDao().getAll().map { PlaceId(it.id) }
    kit.unitOfWork.run { kit.reconcileWishesPolicy.reconcile(all, this) }
  }

  /** 場所の手でのまとめ・削除の、最後の取り消しの番号（画面のスナックバーと同じ）。 */
  private var lastPlaceUndo: UndoToken? = null

  /** [from] を [into] にまとめる（場所の編集の「まとめる」と同じ道）。まとめたら true。 */
  private suspend fun mergePlaces(from: Uuid, into: Uuid): Boolean {
    val token = kit.mergePlaces.merge(from, into) ?: return false
    lastPlaceUndo = token
    return true
  }

  /** 場所を手で消す（場所の編集の「削除」と同じ道）。 */
  private suspend fun deletePlace(placeId: Uuid): DeletePlaceUseCase.Result = kit.deletePlace.delete(placeId).also { result ->
    if (result is DeletePlaceUseCase.Result.Deleted) lastPlaceUndo = result.undoToken
  }

  private suspend fun undoPlaceChange(): Boolean = lastPlaceUndo?.let { kit.unitOfWork.undo(it) } ?: false

  /** 記録なしで行った（編集の保存と同じく、場所の集約を Unit of Work で書く）。[visitedOn] はその日の時刻。 */
  private suspend fun fulfillWithoutRecord(placeId: Uuid, priority: Priority, visitedOn: Long?): Boolean = kit.unitOfWork.run {
    val place = load(kit.places, PlaceId(placeId))!!
    val date = visitedOn?.let { VisitDate.of(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate(), LocalDate.now()) }
    val stops = kit.placeStops.loadStopsOf(PlaceId(placeId))
    val result = place.fulfillWithoutRecord(place.wish?.rowId ?: newUuid(), priority, date, ZoneId.systemDefault(), stops, Instant.now())
    save(kit.places, place)
    result == Place.FulfillResult.FULFILLED
  }

  /** その場所の立ち寄りを選んで行った（場所の編集と同じく、場所の集約を Unit of Work で書く）。 */
  private suspend fun fulfillAtChosenStop(placeId: Uuid, stopId: Uuid): Boolean = kit.unitOfWork.run {
    val place = load(kit.places, PlaceId(placeId))!!
    val stops = kit.placeStops.loadStopsOf(PlaceId(placeId))
    val result = place.fulfillAtChosenStop(place.wish?.rowId ?: newUuid(), Priority.MEDIUM, StopId(stopId), stops, Instant.now())
    save(kit.places, place)
    result == Place.FulfillResult.FULFILLED
  }

  /** 別の場所として残す（場所の編集と同じく、場所の集約を Unit of Work で書く）。 */
  private suspend fun keepSeparate(placeId: Uuid) = kit.unitOfWork.run {
    val place = load(kit.places, PlaceId(placeId))!!
    assertTrue(place.keepSeparate(Instant.now()))
    save(kit.places, place)
  }

  /** 行きたいから外す（行かずにやめた）。 */
  private suspend fun removeWish(placeId: Uuid) = kit.unitOfWork.run {
    val place = load(kit.places, PlaceId(placeId))!!
    place.removeWish()
    save(kit.places, place)
  }

  /** 記録なしで行った日の時刻（その日の始まり）。 */
  private fun startOfDay(at: Long): Long = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

  private suspend fun wish(placeId: Uuid, at: Long, priority: Int = 1) {
    database.wishlistDao().insert(WishlistEntity(placeId = placeId, priority = priority, createdAt = Date(at), updatedAt = Date(at)))
  }

  /** [placeId] を 1 日目に入れた計画を作る。 */
  private suspend fun plan(placeId: Uuid): Uuid {
    val planId = PlanEntity(title = "計画", createdAt = Date(BASE), updatedAt = Date(BASE)).also { database.planDao().insertPlan(it) }.id
    database.planDao().insertItem(PlanItemEntity(planId = planId, dayIndex = 1, position = 0, placeId = placeId))
    return planId
  }

  private suspend fun stopOf(stopId: Uuid): StopEntity = database.stopDao().getByIds(listOf(stopId)).single()

  private companion object {
    const val BASE = 1_760_000_000_000L
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
    const val DAY = 24 * HOUR
    const val LAT = 35.0
    const val LNG = 135.0
  }
}
