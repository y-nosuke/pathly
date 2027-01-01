package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityResolution
import com.pathly.domain.place.FakePlaceAllocationQueries
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.MapPoi
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.testPlace
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.query.PlaceNameQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.uuid.Uuid

/**
 * 名前の解決（→ docs/specs/stops.md の「名前が付く条件」・docs/specs/places.md の「同じ施設の場所が 2 つになったとき」・adr/0014・adr/0074）。
 *
 * Places は偽物（[FakeLookup]）で、呼ばれた回数を数える。アウトボックスは [FakeOutbox]（済んだイベントが消えるかを見る）。
 */
class ResolvePlaceNameUseCaseTest {

  private val now = Instant.parse("2026-12-13T03:00:00Z")
  private val clock = Clock.fixed(now, ZoneOffset.UTC)
  private val places = FakePlaceRepository()
  private val outbox = FakeOutbox()
  private val unitOfWork = testUnitOfWork(outbox = outbox)
  private val lookup = FakeLookup()
  private val targets = FakeNameQueries()
  private val useCase = ResolvePlaceNameUseCase(
    unitOfWork,
    places,
    lookup,
    FakePlaceAllocationQueries(places),
    targets,
    MergePlacesUseCase(unitOfWork, places, FakePlanLinkQueries(FakePlanRepository(), FakePlanDraftRepository()), clock),
    clock,
  )

  private val shrine = FacilityLink("gp-shrine", "神社", "住所", coordinate = Coordinate(35.1, 139.1))

  /** Places の偽物。[result] を返し、呼ばれた回数を数える。[during] は問い合わせの間に起きること。 */
  private class FakeLookup : PlaceNameLookup {
    var result: PlaceNameLookup.Result = PlaceNameLookup.Result.NoMatch
    var calls = 0
    var during: suspend () -> Unit = {}

    override suspend fun lookup(at: Coordinate): PlaceNameLookup.Result {
      calls++
      during()
      return result
    }

    /** アイコンの ID で引いたときの答え（無い ID は見つからない）。 */
    val byMapPoi = mutableMapOf<String, PlaceNameLookup.Result>()

    override suspend fun lookupMapPoi(mapPoiId: String): PlaceNameLookup.Result = byMapPoi[mapPoiId] ?: PlaceNameLookup.Result.NoMatch
  }

  private class FakeNameQueries : PlaceNameQueries {
    val byTrack = mutableMapOf<TrackId, List<PlaceId>>()
    override suspend fun loadPlacesWithoutFacility(trackId: TrackId): List<PlaceId> = byTrack[trackId].orEmpty()
  }

  /** 名前をまだ引いていない場所 [id] と、そのアウトボックスのイベントを置く。 */
  private suspend fun pendingPlace(id: Uuid, name: String? = null) {
    places.put(testPlace(id, name = name))
    outbox.add(listOf(ResolvePlaceName(PlaceId(id))))
  }

  @Test
  fun found_linksFacility_andCompletesTheEvent() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceNameLookup.Result.Found(shrine)

    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertEquals(shrine, places[uuid(1)]?.facility)
    assertEquals(FacilityResolution(now), places[uuid(1)]?.resolution)
    assertTrue(outbox.pending.isEmpty())
  }

  /** 通信できないときに地図のアイコンから登録した場所（→ adr/0083）。 */
  private suspend fun pendingMapPoi(id: Uuid) {
    places.put(testPlace(id, mapPois = listOf(MapPoi("poi-1", "神社"))))
    outbox.add(listOf(ResolvePlaceName(PlaceId(id))))
  }

  @Test
  fun mapPoi_isLookedUpByItsId_notByTheNearestFacility() = runTest {
    pendingMapPoi(uuid(1))
    lookup.result = PlaceNameLookup.Result.Found(FacilityLink("gp-next", "隣の店"))
    lookup.byMapPoi["poi-1"] = PlaceNameLookup.Result.Found(shrine)

    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertEquals(shrine, places[uuid(1)]?.facility)
    assertEquals("アイコンの ID は残す（次に押したとき分かる）", listOf("poi-1"), places[uuid(1)]?.mapPois?.map { it.id })
    assertEquals("座標では引かない", 0, lookup.calls)
  }

  @Test
  fun mapPoi_goneFromGoogle_isResolvedWithoutTheNearestFacility() = runTest {
    pendingMapPoi(uuid(1))
    lookup.result = PlaceNameLookup.Result.Found(FacilityLink("gp-next", "隣の店"))

    assertEquals(ResolvePlaceNameUseCase.Outcome.NOT_FOUND, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertNull(places[uuid(1)]?.facility)
    assertEquals(FacilityResolution(now), places[uuid(1)]?.resolution)
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun mapPoi_offline_keepsTheEvent() = runTest {
    pendingMapPoi(uuid(1))
    lookup.byMapPoi["poi-1"] = PlaceNameLookup.Result.NotAttempted

    assertEquals(ResolvePlaceNameUseCase.Outcome.NOT_ATTEMPTED, useCase.resolveDeferred(PlaceId(uuid(1))))
    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(1)))), outbox.pending)
  }

  @Test
  fun mapPoi_thatWasTheApiId_isNotKeptTwice() = runTest {
    // v33 への移行で、API の ID だった行もアイコンの ID として移ってくる。確かめて同じ ID だったら外す。
    places.put(testPlace(uuid(1), mapPois = listOf(MapPoi("gp-shrine", "神社"))))
    outbox.add(listOf(ResolvePlaceName(PlaceId(uuid(1)))))
    lookup.byMapPoi["gp-shrine"] = PlaceNameLookup.Result.Found(shrine)

    useCase.resolveDeferred(PlaceId(uuid(1)))

    assertEquals(shrine, places[uuid(1)]?.facility)
    assertEquals(emptyList<MapPoi>(), places[uuid(1)]?.mapPois)
  }

  @Test
  fun offline_writesNothing_keepsTheEvent_andResolvesWhenBackOnline() = runTest {
    // 圏外で立ち寄りが始まる → 名前は引けず、イベントが残る。
    pendingPlace(uuid(1))
    lookup.result = PlaceNameLookup.Result.NotAttempted

    assertEquals(ResolvePlaceNameUseCase.Outcome.NOT_ATTEMPTED, useCase.resolveDeferred(PlaceId(uuid(1))))
    assertNull(places[uuid(1)]?.resolution)
    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(1)))), outbox.pending)

    // 通信が戻る → 次に動いたときに付く。
    lookup.result = PlaceNameLookup.Result.Found(shrine)
    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))
    assertEquals("gp-shrine", places[uuid(1)]?.facility?.googlePlaceId)
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun stoppedWhileLookingUp_keepsTheEvent_andResolvesNextTime() = runTest {
    pendingPlace(uuid(1))
    // 問い合わせの途中で止まる（プロセスが落ちる・通信が切れて例外）。
    lookup.during = { throw IOException("止まった") }

    assertTrue(runCatching { useCase.resolveDeferred(PlaceId(uuid(1))) }.exceptionOrNull() is IOException)
    assertEquals(setOf(ResolvePlaceName(PlaceId(uuid(1)))), outbox.pending)

    lookup.during = {}
    lookup.result = PlaceNameLookup.Result.Found(shrine)
    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))
    assertEquals("gp-shrine", places[uuid(1)]?.facility?.googlePlaceId)
  }

  @Test
  fun alreadyResolved_doesNotAskPlacesAgain() = runTest {
    // 同じ場所のイベントが重なっても（積み直された・二度動いた）、問い合わせは 1 回（→ adr/0014）。
    pendingPlace(uuid(1))
    lookup.result = PlaceNameLookup.Result.NoMatch

    useCase.resolveDeferred(PlaceId(uuid(1)))
    outbox.add(listOf(ResolvePlaceName(PlaceId(uuid(1)))))
    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertEquals(1, lookup.calls)
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun noMatch_recordsThatPlacesWasAsked_withoutFacility() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceNameLookup.Result.NoMatch

    useCase.resolveDeferred(PlaceId(uuid(1)))

    assertNull(places[uuid(1)]?.facility)
    assertEquals(FacilityResolution(now), places[uuid(1)]?.resolution)
  }

  @Test
  fun placeDeletedWhileLookingUp_endsNormally_andLeavesNoEvent() = runTest {
    pendingPlace(uuid(1))
    lookup.result = PlaceNameLookup.Result.Found(shrine)
    // 問い合わせの後・書く前に場所が消える（本物ではイベントも CASCADE で消える）。
    lookup.during = {
      places.remove(PlaceId(uuid(1)))
      outbox.complete(listOf(ResolvePlaceName(PlaceId(uuid(1)))))
    }

    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    assertNull(places[uuid(1)])
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun sameFacilityHeldByAnotherPlace_mergesAnEmptyPlaceIntoIt() = runTest {
    places.put(testPlace(uuid(2), facility = shrine))
    pendingPlace(uuid(1))
    lookup.result = PlaceNameLookup.Result.Found(shrine)

    assertEquals(ResolvePlaceNameUseCase.Outcome.DONE, useCase.resolveDeferred(PlaceId(uuid(1))))

    // 中身の無い場所は聞かずにまとめる（→ adr/0037）。
    assertNull(places[uuid(1)])
    assertNotNull(places[uuid(2)])
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun sameFacilityHeldByAnotherPlace_keepsANamedPlaceWithoutFacility() = runTest {
    places.put(testPlace(uuid(2), facility = shrine))
    pendingPlace(uuid(1), name = "いつもの神社")
    lookup.result = PlaceNameLookup.Result.Found(shrine)

    assertEquals(ResolvePlaceNameUseCase.Outcome.REFUSED, useCase.resolveDeferred(PlaceId(uuid(1))))

    // 名前を付けた場所は勝手にまとめず、どの施設か分かったことだけ記録する（確認待ち → adr/0037）。
    assertNull(places[uuid(1)]?.facility)
    assertEquals("gp-shrine", places[uuid(1)]?.resolution?.sameFacilityGooglePlaceId)
    assertTrue(outbox.pending.isEmpty())
  }

  @Test
  fun resolveAgain_asksAgainForPlacesWithoutFacility_andCountsRefused() = runTest {
    // 手動の「場所を取得」は、引いたが見つからなかった場所も引き直す。
    places.put(testPlace(uuid(1), resolution = FacilityResolution(Instant.parse("2026-01-01T00:00:00Z"))))
    places.put(testPlace(uuid(2), facility = shrine))
    places.put(testPlace(uuid(3), name = "いつもの神社"))
    targets.byTrack[TrackId(uuid(9))] = listOf(PlaceId(uuid(1)), PlaceId(uuid(3)))
    lookup.result = PlaceNameLookup.Result.Found(shrine.copy(googlePlaceId = "gp-cafe"))

    // 場所 1 はカフェ、場所 3 は神社（場所 2 が持っている）と分かる。
    lookup.during = { if (lookup.calls == 2) lookup.result = PlaceNameLookup.Result.Found(shrine) }
    val result = useCase.resolveAgain(uuid(9))

    assertEquals(2, lookup.calls)
    assertEquals("gp-cafe", places[uuid(1)]?.facility?.googlePlaceId)
    assertEquals(ResolvePlaceNameUseCase.ResolveAgainResult(refused = 1, notFound = 0), result)
    assertEquals("gp-shrine", places[uuid(3)]?.resolution?.sameFacilityGooglePlaceId)
  }

  @Test
  fun resolveAgain_countsPlacesThatStayUndecided() = runTest {
    places.put(testPlace(uuid(1), resolution = FacilityResolution(Instant.parse("2026-01-01T00:00:00Z"))))
    targets.byTrack[TrackId(uuid(9))] = listOf(PlaceId(uuid(1)))
    lookup.result = PlaceNameLookup.Result.NoMatch

    assertEquals(ResolvePlaceNameUseCase.ResolveAgainResult(refused = 0, notFound = 1), useCase.resolveAgain(uuid(9)))
  }
}
