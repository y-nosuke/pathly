package com.pathly.domain.place

import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.policy.Policy
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.FakeOutbox
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * 場所の確保（→ docs/specs/places.md の「同じ場所を二重に作らない」・adr/0023・adr/0025）。既存の場所に寄せるか、無ければ作る。
 * 作ったときだけ [PlaceCreated] を出す（→ adr/0073）。
 */
class PlaceAllocationTest {

  private val clock = Clock.fixed(Instant.parse("2026-05-01T00:00:00Z"), ZoneOffset.UTC)
  private val places = FakePlaceRepository()
  private val created = mutableListOf<PlaceCreated>()
  private val outbox = FakeOutbox()
  private val unitOfWork = testUnitOfWork(
    object : Policy {
      override fun handles(event: DomainEvent) = event is PlaceCreated

      override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
        created += event as PlaceCreated
      }
    },
    outbox = outbox,
  )
  private val allocation = testPlaceAllocation(places, clock)

  private val here = Coordinate(35.0, 139.0)

  /** [here] から北へ [meters] だけ離れた地点（緯度 1 度 ≒ 111km）。 */
  private fun north(meters: Double) = Coordinate(here.latitude + meters / 111_000.0, here.longitude)

  private suspend fun detected(center: Coordinate) = unitOfWork.run { allocation.forDetectedStay(this, center) }

  private suspend fun user(
    anchor: Coordinate = here,
    facility: FacilityLink? = null,
    mapPoi: MapPoi? = null,
    name: String? = null,
    newPlace: Boolean = false,
    markResolved: Boolean = true,
  ) = unitOfWork.run { allocation.forUser(this, anchor, facility.toLink(mapPoi), PlaceName.of(name), newPlace, markResolved) }

  private fun FacilityLink?.toLink(mapPoi: MapPoi?) = if (this == null && mapPoi == null) null else FacilityToLink(this, mapPoi)

  // ---- 座標で寄せる ----

  @Test
  fun detectedStay_noPlaceNearby_createsDetectedPlace_andAnnouncesIt() = runTest {
    val allocated = detected(here)

    assertTrue(allocated.created)
    val place = checkNotNull(places[allocated.placeId.value])
    assertEquals(PlaceSource.DETECTED, place.source)
    assertEquals(here, place.anchor)
    assertNull("名前・地域は後で引く", place.name)
    assertEquals(listOf(PlaceCreated(allocated.placeId)), created)
  }

  @Test
  fun detectedStay_placeWithin30m_reusesIt_withoutCreatingOrSaving() = runTest {
    places.put(testPlace(id = uuid(7), anchor = north(25.0), source = PlaceSource.DETECTED))

    val allocated = detected(here)

    assertEquals(AllocatedPlace(PlaceId(uuid(7)), created = false), allocated)
    assertEquals(1, places.all.size)
    assertEquals("何も変えない場所は保存しない（取り消しの控えを捨てない）", 0, places.saveCount)
    assertTrue(created.isEmpty())
  }

  @Test
  fun detectedStay_placeBeyond30m_createsAnother() = runTest {
    places.put(testPlace(id = uuid(7), anchor = north(40.0), source = PlaceSource.DETECTED))

    val allocated = detected(here)

    assertTrue(allocated.created)
    assertNotEquals(PlaceId(uuid(7)), allocated.placeId)
  }

  @Test
  fun detectedStay_severalWithin30m_reusesTheNearest() = runTest {
    places.put(testPlace(id = uuid(9), anchor = north(2.0), source = PlaceSource.DETECTED))
    places.put(testPlace(id = uuid(4), anchor = north(20.0), source = PlaceSource.DETECTED))

    assertEquals(PlaceId(uuid(9)), detected(here).placeId)
  }

  @Test
  fun detectedStay_doesNotPromoteDetectedPlace() = runTest {
    places.put(testPlace(id = uuid(7), anchor = here, source = PlaceSource.DETECTED))

    detected(here)

    assertEquals(PlaceSource.DETECTED, places[uuid(7)]?.source)
  }

  // ---- 自分で選んだ場所 ----

  @Test
  fun user_reusesNearbyDetectedPlace_andPromotesItToUser() = runTest {
    places.put(testPlace(id = uuid(7), anchor = north(10.0), source = PlaceSource.DETECTED))

    val allocated = user()

    assertEquals(AllocatedPlace(PlaceId(uuid(7)), created = false), allocated)
    assertEquals("自分で触った場所は自動の回収から守る", PlaceSource.USER, places[uuid(7)]?.source)
  }

  @Test
  fun user_reusesNearbyPlace_keepsItsName() = runTest {
    places.put(testPlace(id = uuid(7), name = "自宅", anchor = here, resolution = FacilityResolution(Instant.EPOCH)))

    user(name = "別名")

    assertEquals("命名済みの名前は上書きしない", "自宅", places[uuid(7)]?.name?.value)
  }

  @Test
  fun user_typedName_namesNewPlace_andMarksResolved() = runTest {
    val allocated = user(name = " 手動カフェ ")

    val place = checkNotNull(places[allocated.placeId.value])
    assertTrue(allocated.created)
    assertEquals(PlaceSource.USER, place.source)
    assertEquals("手動カフェ", place.name?.value)
    assertNull(place.facility)
    assertEquals("自分で決めた印（自動の名前の解決で上書きしない）", clock.instant(), place.resolution?.resolvedAt)
  }

  @Test
  fun user_noNameNorMarkResolved_leavesPlaceForAutoNaming() = runTest {
    // 今ここを立ち寄りで名前も施設も選ばなかったとき。検出の立ち寄りと同じく、後で自動で名前を引く。
    val allocated = user(markResolved = false)

    val place = checkNotNull(places[allocated.placeId.value])
    assertNull(place.name)
    assertNull(place.resolution)
  }

  @Test
  fun user_newPlace_doesNotReuseNearbyPlace() = runTest {
    places.put(testPlace(id = uuid(7), anchor = here))

    val allocated = user(name = "日高屋", newPlace = true)

    assertTrue(allocated.created)
    assertEquals("日高屋", places[allocated.placeId.value]?.name?.value)
    assertEquals(2, places.all.size)
  }

  // ---- 施設で寄せる ----

  @Test
  fun user_facility_linksNewPlace_keepingOwnNameAndTheFacilityName() = runTest {
    // 「スタバだけど自分は休憩と呼ぶ」。名前と施設名は別の列なので両立する。
    val allocated = user(facility = FacilityLink("gp-9", "スタバ"), name = "休憩")

    val place = checkNotNull(places[allocated.placeId.value])
    assertEquals("休憩", place.name?.value)
    assertEquals(FacilityLink("gp-9", "スタバ"), place.facility)
    assertEquals(clock.instant(), place.resolution?.resolvedAt)
  }

  @Test
  fun user_facilityHeldElsewhere_reusesThatPlace_evenBeyond30m() = runTest {
    places.put(testPlace(id = uuid(77), anchor = north(200.0), source = PlaceSource.DETECTED, facility = FacilityLink("gp-9", "スタバ")))

    val allocated = user(facility = FacilityLink("gp-9", "スタバ（別の名前）"))

    assertEquals(AllocatedPlace(PlaceId(uuid(77)), created = false), allocated)
    assertEquals("分かっている施設情報は上書きしない", "スタバ", places[uuid(77)]?.facility?.name)
    assertEquals(PlaceSource.USER, places[uuid(77)]?.source)
  }

  @Test
  fun user_facility_doesNotJoinNeighbourByCoordinate() = runTest {
    // 隣の店（30m 以内・別の施設）には相乗りしない（→ adr/0025）。
    places.put(testPlace(id = uuid(7), anchor = here, facility = FacilityLink("gp-other", "隣の店")))

    val allocated = user(facility = FacilityLink("gp-9", "日高屋"))

    assertTrue(allocated.created)
    assertEquals("gp-9", places[allocated.placeId.value]?.facility?.googlePlaceId)
  }

  @Test
  fun user_facilityWithoutName_linksTheNameWhenFound() = runTest {
    places.put(testPlace(id = uuid(77), facility = FacilityLink("gp-9", name = null)))

    user(facility = FacilityLink("gp-9", "日高屋"))

    assertEquals("施設名がまだ分かっていない場所には付ける", "日高屋", places[uuid(77)]?.facility?.name)
  }

  // ---- 再解析の候補 ----

  @Test
  fun candidate_newPlace_bakesFacility_atDetectedCenter() = runTest {
    val facility = FacilityLink("gp-1", "カフェ", address = "住所", coordinate = Coordinate(35.01, 139.01))

    val allocated = unitOfWork.run { allocation.forCandidate(this, here, facility) }

    val place = checkNotNull(places[allocated.placeId.value])
    assertEquals(PlaceSource.DETECTED, place.source)
    assertEquals("アンカーは検出した重心（施設の代表点は表示用 → adr/0023）", here, place.anchor)
    assertEquals(facility, place.facility)
    assertEquals(clock.instant(), place.resolution?.resolvedAt)
  }

  @Test
  fun candidate_resolvedPlaceOfSameFacility_isReusedAsIs() = runTest {
    places.put(testPlace(id = uuid(7), anchor = north(100.0), facility = FacilityLink("gp-zoo", "動物園"), resolution = FacilityResolution(Instant.EPOCH)))

    val allocated = unitOfWork.run { allocation.forCandidate(this, here, FacilityLink("gp-zoo", "動物園（候補）")) }

    assertEquals(AllocatedPlace(PlaceId(uuid(7)), created = false), allocated)
    assertEquals("解決済みの場所には焼き直さない", "動物園", places[uuid(7)]?.facility?.name)
    assertEquals(0, places.saveCount)
  }

  @Test
  fun candidate_goesToThePlaceWhoseNameItShowed_notToAnOlderUnnamedNeighbour() = runTest {
    places.put(testPlace(id = uuid(7), anchor = here))
    places.put(testPlace(id = uuid(8), anchor = north(10.0), mapPois = listOf(icon)))

    val allocated = unitOfWork.run { allocation.forCandidate(this, here, facility = null, namedAfter = PlaceId(uuid(8))) }
    val gone = unitOfWork.run { allocation.forCandidate(this, here, facility = null, namedAfter = PlaceId(uuid(99))) }

    assertEquals(PlaceId(uuid(8)), allocated.placeId)
    assertEquals("名前を借りた場所が消えていたら座標で寄せる", PlaceId(uuid(7)), gone.placeId)
  }

  @Test
  fun candidate_withoutFacility_reusesNearbyPlace_withoutMarkingResolved() = runTest {
    places.put(testPlace(id = uuid(7), anchor = here, source = PlaceSource.DETECTED))

    val allocated = unitOfWork.run { allocation.forCandidate(this, here, facility = null) }

    assertEquals(PlaceId(uuid(7)), allocated.placeId)
    assertNull("名前は後で自動で引く", places[uuid(7)]?.resolution)
  }

  // ---- id ----

  @Test
  fun twoPlacesInOneUnitOfWork_getDistinctIds() = runTest {
    val (a, b) = unitOfWork.run {
      allocation.forUser(this, here, facility = null, name = null, newPlace = true, markResolved = true) to
        allocation.forUser(this, here, facility = null, name = null, newPlace = true, markResolved = true)
    }

    assertNotEquals(a.placeId, b.placeId)
    assertEquals(2, places.all.size)
    assertEquals(listOf(PlaceCreated(a.placeId), PlaceCreated(b.placeId)), created)
  }

  @Test
  fun createdPlace_isUndoneWithTheWrite() = runTest {
    val undoable = unitOfWork.runUndoable { allocation.forUser(this, here, facility = null, name = PlaceName.of("売店"), newPlace = true, markResolved = true) }
    assertFalse(places.all.isEmpty())

    assertTrue(unitOfWork.undo(undoable.undoToken))

    assertTrue("作った場所は取り消しで消える", places.all.isEmpty())
  }

  // ---- 地図のアイコンの ID（→ adr/0083） ----

  private val icon = MapPoi("poi-1", "神社")
  private val shrine = FacilityLink("gp-shrine", "神社", "住所")

  @Test
  fun mapPoi_confirmed_keepsBothIdsApart_andNextTimeFindsThePlaceByEither() = runTest {
    val first = user(facility = shrine, mapPoi = icon)

    val place = checkNotNull(places[first.placeId.value])
    assertEquals("確かめた施設は API の ID", shrine, place.facility)
    assertEquals("アイコンの ID は別に持つ", listOf(icon), place.mapPois)
    assertTrue("確かめ終わっているので仕事は積まない", outbox.pending.isEmpty())

    // 遠くの座標で選んでも、アイコンの ID・API の ID のどちらでも同じ場所。
    assertEquals(first.placeId, user(anchor = north(500.0), mapPoi = icon).placeId)
    assertEquals(first.placeId, user(anchor = north(500.0), facility = shrine).placeId)
    assertEquals(1, places.all.size)
  }

  @Test
  fun mapPoi_notConfirmed_waitsForFacility_andAsksToResolveLater() = runTest {
    val allocated = user(mapPoi = icon, name = "いつもの")

    val place = checkNotNull(places[allocated.placeId.value])
    assertNull("確かめるまで施設は付けない", place.facility)
    assertEquals(listOf(icon), place.mapPois)
    assertNull("自分で名前を付けても、確かめる仕事は残す", place.resolution)
    assertEquals(setOf(ResolvePlaceName(allocated.placeId)), outbox.pending)
  }

  @Test
  fun mapPoi_ofRegisteredFacility_isRememberedByThatPlace() = runTest {
    places.put(testPlace(id = uuid(7), facility = shrine, anchor = north(500.0)))

    val allocated = user(facility = shrine, mapPoi = icon)

    assertEquals(PlaceId(uuid(7)), allocated.placeId)
    assertEquals(listOf(icon), places[uuid(7)]?.mapPois)
  }

  @Test
  fun sameIdOnEitherSide_isTheSamePlace() = runTest {
    // アイコンの ID が API の ID と同じ施設・どちらか分からないまま移した行（v33）。
    places.put(testPlace(id = uuid(7), facility = FacilityLink("same-1", "神社"), anchor = north(500.0)))
    places.put(testPlace(id = uuid(8), mapPois = listOf(MapPoi("same-2", "カフェ")), anchor = north(500.0)))

    assertEquals(PlaceId(uuid(7)), user(mapPoi = MapPoi("same-1", "神社")).placeId)
    assertEquals(PlaceId(uuid(8)), user(facility = FacilityLink("same-2", "カフェ")).placeId)
    assertEquals("same-2", places[uuid(8)]?.facility?.googlePlaceId)
  }

  @Test
  fun mapPoi_heldByAPlace_doesNotStealFacilityOfAnother() = runTest {
    // アイコンの ID を持つ場所と、API の ID を持つ場所が別々にある（通信できないときに登録して、まだまとめていない）。
    places.put(testPlace(id = uuid(7), mapPois = listOf(icon)))
    places.put(testPlace(id = uuid(8), facility = shrine, anchor = north(500.0)))

    val allocated = user(facility = shrine, mapPoi = icon)

    assertEquals(PlaceId(uuid(7)), allocated.placeId)
    assertNull(places[uuid(7)]?.facility)
    assertEquals(shrine, places[uuid(8)]?.facility)
  }
}
