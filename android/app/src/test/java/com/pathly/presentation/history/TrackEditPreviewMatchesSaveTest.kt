package com.pathly.presentation.history

import com.pathly.domain.photo.FakePhotoStore
import com.pathly.domain.place.FakePlaceRepository
import com.pathly.domain.place.Place
import com.pathly.domain.place.Priority
import com.pathly.domain.place.Wish
import com.pathly.domain.place.WishFulfillment
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.place.testFacilityResolver
import com.pathly.domain.place.testPlace
import com.pathly.domain.place.testPlaceAllocation
import com.pathly.domain.plan.FakePlanDraftRepository
import com.pathly.domain.plan.FakePlanLinkQueries
import com.pathly.domain.plan.FakePlanRepository
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.policy.RecycleUnusedPlacesPolicy
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.recording.FakeRecordingQueries
import com.pathly.domain.recording.FakeRecordingRepository
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.testUnitOfWork
import com.pathly.domain.track.FakeTrackRepository
import com.pathly.domain.track.TrackBackedPlaceStopsQueries
import com.pathly.domain.track.at
import com.pathly.domain.track.testStop
import com.pathly.domain.track.testTrack
import com.pathly.domain.usecase.NewStop
import com.pathly.domain.usecase.NewStopPlace
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.domain.usecase.StopPlaceTarget
import com.pathly.domain.usecase.TrackEdit
import com.pathly.domain.usecase.TrackEditUseCase
import com.pathly.testing.uuid
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 経路詳細で、画面に見せていた姿（[previewTrackEdits]）と［保存］した結果（[TrackEditUseCase.saveEdits]）が同じになることを、同じ操作の列を
 * 両方に当てて確かめる（→ docs/specs/screens.md の「保存」・adr/0081）。場所の決め方だけは表示と保存で実装が別なので
 * （`PreviewPlaces`・`AllocatingTrackEditPlaces`）、片方だけ直すとここで落ちる。
 *
 * 次は表示と保存が違ってよいので、比べる場面に入れない。
 * - 足した・選び直した施設や地点が、保存のときに既存の場所に寄る: 表示は寄せ先を知らず、仮の場所で見せる（→ adr/0081）。
 * - 施設を API で確かめて初めて分かる情報（名前・住所・業種）: 溜めている間は確かめない。
 * - 立ち寄りの増減・期間の変更に合わせた、保存のときの行きたいの見直し（`ReconcileWishesPolicy`。行きたいの場所に立ち寄りを足すと終わる・
 *   消すと戻る）: 表示は旗の操作だけを映し、見直しは予測しない。見直しで旗が変わらない前提（[WISHED_AT] は全部の立ち寄りより後）にする。
 */
class TrackEditPreviewMatchesSaveTest {

  private val tracks = FakeTrackRepository()
  private val places = FakePlaceRepository()
  private val clock = Clock.fixed(at(2000), ZoneOffset.UTC)
  private val placeStops = TrackBackedPlaceStopsQueries(tracks)
  private val useCase = TrackEditUseCase(
    testUnitOfWork(
      ReconcileWishesPolicy(places, placeStops, clock),
      RecycleUnusedPlacesPolicy(places, placeStops, FakePlanLinkQueries(FakePlanRepository(), FakePlanDraftRepository()), FakeRecordingQueries(FakeRecordingRepository())),
    ),
    tracks,
    places,
    testPlaceAllocation(places, clock),
    placeStops,
    clock,
    testFacilityResolver(places),
    FakePhotoStore(),
  )

  /** 経路 1: カフェ（立ち寄り 1・2）→ 公園（立ち寄り 3）。八幡宮は登録済みで、立ち寄りは無い。 */
  private fun givenTrack() {
    tracks.put(
      testTrack(
        TRACK,
        name = "前の名前",
        stops = listOf(
          testStop(uuid(1), CAFE, arrivalMin = 60, note = "朝"),
          testStop(uuid(2), CAFE, arrivalMin = 80, note = "昼"),
          testStop(uuid(3), PARK, arrivalMin = 100),
        ),
      ),
    )
    places.put(testPlace(CAFE, name = "カフェ"))
    places.put(
      testPlace(
        PARK,
        name = "公園",
        wish = Wish(uuid(701), Priority.HIGH, WISHED_AT, WISHED_AT),
        // 立ち寄りを指さない回（「記録なしで」終えた）。立ち寄りの見直しで消えない。
        fulfillments = listOf(WishFulfillment(uuid(702), Priority.HIGH, at(0), at(10), WishFulfillmentSource.UNRECORDED, stopId = null)),
      ),
    )
    places.put(testPlace(SHRINE, name = "八幡宮"))
  }

  // ---- 場面 ----

  @Test
  fun `名前・お気に入り・メモ・期間・消す・まとめるを続けて行う`() = runTest {
    givenTrack()

    val result = previewAndSave(
      TrackEdit.Rename(" 鎌倉 "),
      TrackEdit.ChangeFavorite(true),
      TrackEdit.EditStopNote(stop(2), Note.of("夜")),
      TrackEdit.ChangeStopPeriod(stop(2), StayPeriod(at(90), at(120))),
      TrackEdit.RemoveStops(setOf(stop(3))),
      TrackEdit.MergeStops(setOf(stop(1), stop(2))),
    )

    assertEquals("鎌倉", result.name)
    assertTrue(result.favorite)
    val merged = result.stops.single()
    assertEquals(StayPeriod(at(60), at(120)), merged.period)
    assertEquals("朝\n夜", merged.note)
  }

  @Test
  fun `違う場所の立ち寄りは_どちらもまとめない`() = runTest {
    givenTrack()

    val result = previewAndSave(TrackEdit.MergeStops(setOf(stop(1), stop(3))))

    assertEquals(3, result.stops.size)
  }

  @Test
  fun `足した立ち寄りのピンを選んで選び直した後_足した方を消す`() = runTest {
    givenTrack()

    val result = previewAndSave(
      addPointed(50, "神社"),
      TrackEdit.RenamePlace(StopPlaceTarget.OfStop(stop(50)), PlaceName.of("稲荷")),
      TrackEdit.ChangeWish(StopPlaceTarget.OfStop(stop(50)), true),
      // 仮の場所の id は、足した立ち寄りの id。
      TrackEdit.ReassignStop(stop(1), StopPlaceChoice.Existing(uuid(50))),
      TrackEdit.ReassignStop(stop(3), StopPlaceChoice.Existing(uuid(50))),
      TrackEdit.RemoveStops(setOf(stop(50))),
    )

    // 足した方が消えても、選び直した 2 件は同じ場所のままで、名前と旗も残る。
    val (first, cafe, third) = result.stops
    assertEquals("稲荷", first.placeName)
    assertEquals(WishlistFlag.ACTIVE, first.flag)
    assertEquals(first.place, third.place)
    assertEquals(PlaceKey.Registered(CAFE), cafe.place)
  }

  @Test
  fun `足した立ち寄りのピンを選んで選び直した後_足した方を別の新しい場所へ選び直す`() = runTest {
    givenTrack()

    val result = previewAndSave(
      addPointed(50, "神社"),
      TrackEdit.ChangeWish(StopPlaceTarget.OfStop(stop(50)), true),
      TrackEdit.ReassignStop(stop(1), StopPlaceChoice.Existing(uuid(50))),
      TrackEdit.ReassignStop(stop(50), StopPlaceChoice.New("別の店")),
    )

    val shared = result.stops.first()
    val moved = result.stops.last()
    assertEquals("神社" to WishlistFlag.ACTIVE, shared.placeName to shared.flag)
    // 前の場所の旗は引き継がない。
    assertEquals("別の店" to WishlistFlag.NONE, moved.placeName to moved.flag)
  }

  @Test
  fun `足した立ち寄りを消してから_そのピンを選んだ操作は_どちらも飛ばす`() = runTest {
    givenTrack()

    val result = previewAndSave(
      addPointed(50, "神社"),
      TrackEdit.RemoveStops(setOf(stop(50))),
      TrackEdit.ReassignStop(stop(1), StopPlaceChoice.Existing(uuid(50))),
      addExisting(51, uuid(50)),
    )

    assertEquals(listOf(CAFE, CAFE, PARK).map(PlaceKey::Registered), result.stops.map { it.place })
  }

  @Test
  fun `足した立ち寄りに_名前と行きたいを付ける`() = runTest {
    givenTrack()

    val result = previewAndSave(
      addPointed(50, name = null),
      TrackEdit.RenamePlace(StopPlaceTarget.OfStop(stop(50)), PlaceName.of("稲荷")),
      TrackEdit.ChangeWish(StopPlaceTarget.OfStop(stop(50)), true),
    )

    val added = result.stops.last()
    assertEquals("稲荷" to WishlistFlag.ACTIVE, added.placeName to added.flag)
  }

  @Test
  fun `選んだ登録済みの場所がほかで消えたら_その操作はどちらも飛ばす`() = runTest {
    givenTrack()
    val edits = arrayOf(
      TrackEdit.ReassignStop(stop(1), StopPlaceChoice.Existing(SHRINE)),
      addExisting(50, SHRINE),
      TrackEdit.RenamePlace(StopPlaceTarget.Registered(SHRINE_ID), PlaceName.of("別名")),
      TrackEdit.ChangeWish(StopPlaceTarget.Registered(SHRINE_ID), true),
      TrackEdit.Rename("鎌倉"),
    )
    // 消える前は、選んだ場所で見えていた（飛ばすのが、消えたためだと分かるように）。
    assertEquals(2, previewed(edits.toList()).stops.count { it.place == PlaceKey.Registered(SHRINE) })

    places.remove(SHRINE_ID)
    val result = previewAndSave(*edits)

    // ほかの操作は入る。
    assertEquals("鎌倉", result.name)
    assertEquals(listOf(CAFE, CAFE, PARK).map(PlaceKey::Registered), result.stops.map { it.place })
  }

  @Test
  fun `登録済みの場所を選び直した行から_名前と行きたいを直す`() = runTest {
    givenTrack()

    val result = previewAndSave(
      TrackEdit.ReassignStop(stop(1), StopPlaceChoice.Existing(SHRINE)),
      addExisting(50, SHRINE),
      TrackEdit.RenamePlace(StopPlaceTarget.Registered(SHRINE_ID), PlaceName.of("鶴岡八幡宮")),
      TrackEdit.ChangeWish(StopPlaceTarget.Registered(SHRINE_ID), true),
    )

    val rows = result.stops.filter { it.place == PlaceKey.Registered(SHRINE) }
    assertEquals(listOf("鶴岡八幡宮" to WishlistFlag.ACTIVE, "鶴岡八幡宮" to WishlistFlag.ACTIVE), rows.map { it.placeName to it.flag })
  }

  @Test
  fun `行きたいの旗を外して付け直す`() = runTest {
    givenTrack()

    val result = previewAndSave(
      TrackEdit.ChangeWish(StopPlaceTarget.Registered(PARK_ID), false),
      TrackEdit.ChangeWish(StopPlaceTarget.Registered(PARK_ID), true),
    )

    assertEquals(WishlistFlag.ACTIVE, result.registeredFlags[PARK])
  }

  @Test
  fun `行きたいの旗を外すと_行ったことがある旗になる`() = runTest {
    givenTrack()

    val result = previewAndSave(TrackEdit.ChangeWish(StopPlaceTarget.Registered(PARK_ID), false))

    assertEquals(WishlistFlag.FULFILLED, result.registeredFlags[PARK])
  }

  // ---- 両方に当てて比べる ----

  /** 比べる場所。まだ無い場所の id は保存すると変わるので、id ではなく、その場所を使う立ち寄りの組で見る。 */
  private sealed interface PlaceKey {
    data class Registered(val id: Uuid) : PlaceKey

    data class New(val sharedBy: Set<Uuid>) : PlaceKey
  }

  private data class StopResult(val id: Uuid, val period: StayPeriod, val note: String?, val place: PlaceKey, val placeName: String?, val flag: WishlistFlag)

  /**
   * 表示・保存のどちらの結果もこの形にして、丸ごと比べる。
   *
   * @property registeredFlags もとからある場所の旗（立ち寄りが無くなった場所の旗も比べるため、行とは別に持つ）。
   */
  private data class Result(val name: String?, val favorite: Boolean, val stops: List<StopResult>, val registeredFlags: Map<Uuid, WishlistFlag>)

  /** 今の経路・場所に [edits] を当てた見せる姿と、保存した結果が同じことを確かめ、その結果を返す。 */
  private suspend fun previewAndSave(vararg edits: TrackEdit): Result {
    val registered = places.all.mapTo(HashSet()) { it.id.value }
    val shown = previewed(edits.toList())

    useCase.saveEdits(TRACK, edits.toList())

    val saved = saved(registered)
    assertEquals("左が画面に見せていた姿、右が保存した結果", shown, saved)
    return saved
  }

  /** 画面に見せる姿。渡す読み出しは、保存が読むのと同じ集約から組む。 */
  private suspend fun previewed(edits: List<TrackEdit>): Result {
    val track = tracks[TRACK]!!
    val registered = places.all.associateBy { it.id.value }
    val preview = previewTrackEdits(
      TrackView(TRACK, Date.from(track.startTime), track.endTime?.let(Date::from), track.recording, track.name, track.favorite, createdAt = Date.from(track.createdAt), updatedAt = Date.from(track.updatedAt)),
      track.stops.map { StopView(it.id.value, registered.getValue(it.placeId.value).toView(), TRACK, Date.from(it.period.arrival), Date.from(it.period.departure), it.note?.value) },
      edits,
      registered.values.map { it.toRegisteredPlace() },
    )

    // 見せる姿の旗は保存済みと違うものだけなので、無い場所は保存済みの旗で補う。
    fun flagOf(placeId: Uuid) = preview.wishlistFlags[placeId] ?: registered[placeId]?.flag() ?: WishlistFlag.NONE
    return Result(
      name = preview.name,
      favorite = preview.favorite,
      stops = preview.stops.map { row ->
        StopResult(
          id = row.id,
          period = StayPeriod(row.arrivalTime.toInstant(), row.departureTime.toInstant()),
          note = row.note,
          place = if (row.id in preview.pendingPlaceStopIds) {
            PlaceKey.New(preview.stops.filter { it.place.id == row.place.id }.mapTo(HashSet()) { it.id })
          } else {
            PlaceKey.Registered(row.place.id)
          },
          placeName = row.place.name,
          flag = flagOf(row.place.id),
        )
      },
      registeredFlags = registered.keys.associateWith(::flagOf),
    )
  }

  /** 保存した結果。[registered] は、保存の前からあった場所。 */
  private fun saved(registered: Set<Uuid>): Result {
    val track = tracks[TRACK]!!
    return Result(
      name = track.name,
      favorite = track.favorite,
      stops = track.stops.sortedWith(compareBy({ it.period.arrival }, { it.id.value })).map { stop ->
        val place = places[stop.placeId.value]!!
        StopResult(
          id = stop.id.value,
          period = stop.period,
          note = stop.note?.value,
          place = if (place.id.value in registered) {
            PlaceKey.Registered(place.id.value)
          } else {
            PlaceKey.New(track.stops.filter { it.placeId == stop.placeId }.mapTo(HashSet()) { it.id.value })
          },
          placeName = place.name?.value,
          flag = place.flag(),
        )
      },
      registeredFlags = registered.associateWith { places[it]!!.flag() },
    )
  }

  private fun Place.flag(): WishlistFlag = WishlistFlag.of(wish != null, fulfillments.size)

  private fun Place.toView() = PlaceView(id.value, name?.value, anchor.latitude, anchor.longitude, null, null, null, null, null, Date.from(createdAt), Date.from(updatedAt))

  private fun Place.toRegisteredPlace() = RegisteredPlace(id.value, name?.value, anchor.latitude, anchor.longitude, isWishlisted = wish != null, fulfilledWishCount = fulfillments.size)

  // ---- 操作 ----

  private fun stop(id: Int) = StopId(uuid(id))

  /** 地図の空き地点を指して足す（保存のときに必ず新しい場所になる）。 */
  private fun addPointed(id: Int, name: String?) = add(id, NewStopPlace.manual(35.5, 139.5, name, facility = null, pointedOnMap = true))

  /** 場所 [placeId] のピンを選んで足す。 */
  private fun addExisting(id: Int, placeId: Uuid) = add(id, NewStopPlace.Existing(PlaceId(placeId)))

  private fun add(id: Int, place: NewStopPlace) = TrackEdit.AddStops(listOf(NewStop(stop(id), StayPeriod(at(200L + id), at(210L + id)), place)))

  private companion object {
    val TRACK = uuid(1)
    val CAFE = uuid(10)
    val PARK = uuid(20)
    val SHRINE = uuid(30)
    val PARK_ID = PlaceId(PARK)
    val SHRINE_ID = PlaceId(SHRINE)

    /** 行きたいに入れた日時。全部の立ち寄りより後なので、立ち寄りの見直しで終わらない。 */
    val WISHED_AT: Instant = at(1000)
  }
}
