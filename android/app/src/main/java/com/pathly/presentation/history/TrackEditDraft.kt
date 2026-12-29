package com.pathly.presentation.history

import androidx.compose.runtime.Immutable
import com.pathly.domain.photo.Photo
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.query.PlaceView
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.query.StopView
import com.pathly.domain.query.TrackView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.track.Stop
import com.pathly.domain.track.StopMerge
import com.pathly.domain.track.Track
import com.pathly.domain.usecase.NewStop
import com.pathly.domain.usecase.NewStopPlace
import com.pathly.domain.usecase.StopPlaceChoice
import com.pathly.domain.usecase.StopPlaceTarget
import com.pathly.domain.usecase.TrackEdit
import com.pathly.domain.usecase.TrackEditPlaces
import com.pathly.domain.usecase.applyPhotoEdits
import com.pathly.domain.usecase.applyTo
import java.time.Instant
import java.util.Date
import kotlin.uuid.Uuid

// 経路詳細の下書き（→ docs/specs/screens.md の「保存」・adr/0081）。操作を列で溜め、［保存］で最新の経路に順に当てる。
// 画面に見せる姿も、同じ列を読み出しから組んだ集約に当てて作る（決まりは集約の 1 か所 → TrackEdit）。

/** 戻せる操作の数（計画の詳細と同じ）。 */
internal const val TRACK_UNDO_LIMIT = 50

/**
 * 溜めた操作と、一つ戻す・進める・保存中の状態。
 *
 * 戻した操作は [redo] に積み、新しい操作をすると捨てる。戻せるのは新しい方から [TRACK_UNDO_LIMIT] まで（それより前の操作は
 * 下書きに残るが戻せない。操作の列そのものが下書きなので、古い操作を捨てると中身が変わるため）。
 */
@Immutable
data class TrackEditDraft(
  val edits: List<TrackEdit> = emptyList(),
  val redo: List<TrackEdit> = emptyList(),
  /** これより前の操作は戻せない。 */
  val undoFloor: Int = 0,
  /** 保存を書いている最中（→ adr/0066）。この間は編集・戻す・進めるを受け付けない。 */
  val isSaving: Boolean = false,
) {
  val canUndo: Boolean get() = !isSaving && edits.size > undoFloor
  val canRedo: Boolean get() = !isSaving && redo.isNotEmpty()

  /** 下書き（進める分を含む）で足した写真の id。一時置き場の画像の後始末に使う。 */
  val stagedPhotoIds: List<Uuid> get() = (edits + redo).flatMap { it.stagedPhotoIds }

  /** 操作を 1 つ足す（保存中は受け付けない）。 */
  fun with(edit: TrackEdit): TrackEditDraft {
    if (isSaving) return this
    val next = edits + edit
    return copy(edits = next, redo = emptyList(), undoFloor = maxOf(undoFloor, next.size - TRACK_UNDO_LIMIT))
  }

  fun undone(): TrackEditDraft = if (!canUndo) this else copy(edits = edits.dropLast(1), redo = redo + edits.last())

  fun redone(): TrackEditDraft = if (!canRedo) this else copy(edits = edits + redo.last(), redo = redo.dropLast(1))
}

/** この操作で足す写真の id（一時置き場に画像がある）。下書きに残らなければ消す。 */
internal val TrackEdit.stagedPhotoIds: List<Uuid> get() = (this as? TrackEdit.AddPhotos)?.photos.orEmpty().map { it.id }

/**
 * 下書きを当てた経路の姿（画面に見せるもの）。
 *
 * @property stops 到着順の立ち寄り。足した・選び直した立ち寄りの場所はまだ無いので、仮の場所（[pendingPlaceStopIds]）で出す。
 * @property pendingPlaceStopIds 場所が保存のときに決まる立ち寄り（場所の名前・行きたいは、場所の id ではなく立ち寄りで指して溜める）。
 * @property wishlistFlags 保存済みと違う行きたいの旗（場所の id ごと。仮の場所を含む）。
 * @property hasChanges 保存済みの姿と違うか（［保存］を押せるか・戻るときに聞くか）。
 */
@Immutable
data class TrackEditPreview(
  val name: String?,
  val favorite: Boolean,
  val stops: List<StopView>,
  val pendingPlaceStopIds: Set<Uuid> = emptySet(),
  val wishlistFlags: Map<Uuid, WishlistFlag> = emptyMap(),
  val hasChanges: Boolean = false,
  /** 下書きを当てた写真（撮影時刻の順）。 */
  val photos: List<Photo> = emptyList(),
) {
  /** 見出し・上のバーに出す経路（下書きの名前・お気に入り）。 */
  fun applyTo(track: TrackView): TrackView = track.copy(name = name, isFavorite = favorite)
}

/**
 * 保存済みの [track]・[stops] に [edits] を当てた姿を作る。登録済みの場所を選んだ・足したときは、その場所の表示を
 * [registeredPlaces] から引く（無ければ仮の場所）。
 */
internal suspend fun previewTrackEdits(
  track: TrackView,
  stops: List<StopView>,
  edits: List<TrackEdit>,
  registeredPlaces: List<RegisteredPlace>,
  photos: List<Photo> = emptyList(),
): TrackEditPreview {
  if (edits.isEmpty()) return TrackEditPreview(track.name, track.isFavorite, stops.sortedForSheet(), photos = photos)
  val aggregate = track.toAggregate(stops)
  val places = PreviewPlaces(stops, registeredPlaces, aggregate)
  // 比べる相手（保存済みの姿）も集約を通して作る。メモの前後の空白など、集約が整える値で「変わった」と見ないため。
  val saved = TrackEditPreview(aggregate.name, aggregate.favorite, aggregate.toStopViews(track.id, places), photos = photos)
  // 時刻は見た目に出ないので、何でもよい（経路の更新時刻にしか使われない）。
  val now = Instant.EPOCH
  edits.forEach {
    it.applyTo(aggregate, now, places)
    places.settle()
  }
  val preview = TrackEditPreview(
    name = aggregate.name,
    favorite = aggregate.favorite,
    stops = aggregate.toStopViews(track.id, places),
    pendingPlaceStopIds = aggregate.stops.filter { places.isPending(it.placeId) }.mapTo(HashSet()) { it.id.value },
    wishlistFlags = places.changedWishlistFlags(),
    // まとめた立ち寄りの写真は、残る立ち寄りへ移る（保存ではポリシーが指し直す）。
    photos = photos.applyPhotoEdits(edits).map { photo -> places.survivorOf(photo.stopId)?.let { photo.copy(stopId = it) } ?: photo },
  )
  // 名前を直した場所の立ち寄りを消した・選び直したときも、場所の名前は入るので「変わった」と見る。
  return preview.copy(hasChanges = preview.copy(pendingPlaceStopIds = emptySet()) != saved || places.hasRenamedPlaces())
}

private fun Track.toStopViews(trackId: Uuid, places: PreviewPlaces): List<StopView> = stops.map { stop ->
  StopView(
    id = stop.id.value,
    place = places.viewOf(stop.placeId),
    trackId = trackId,
    arrivalTime = Date.from(stop.period.arrival),
    departureTime = Date.from(stop.period.departure),
    note = stop.note?.value,
  )
}.sortedForSheet()

/** 一覧と同じ並び（到着順。同じ時刻は id 順）。 */
private fun List<StopView>.sortedForSheet(): List<StopView> = sortedWith(compareBy<StopView> { it.arrivalTime }.thenBy { it.id })

/** 読み出しから、下書きを当てるための集約を組む（画面の中だけで使い、保存はしない）。 */
private fun TrackView.toAggregate(stops: List<StopView>): Track = Track(
  id = TrackId(id),
  startTime = startTime.toInstant(),
  endTime = endTime?.toInstant(),
  recording = isActive,
  name = name,
  favorite = isFavorite,
  totalDistanceMeters = storedDistanceMeters,
  stops = stops.map { view ->
    Stop(
      id = StopId(view.id),
      placeId = PlaceId(view.place.id),
      // 古い版・読み込んだ控えに出発が到着より前の立ち寄りがあっても落ちないよう、読み出し（RoomTrackRepository）と同じく到着に揃える。
      period = StayPeriod(view.arrivalTime.toInstant(), maxOf(view.arrivalTime.toInstant(), view.departureTime.toInstant())),
      note = Note.of(view.note),
      createdAt = view.arrivalTime.toInstant(),
    )
  },
  createdAt = createdAt.toInstant(),
  updatedAt = updatedAt.toInstant(),
)

/**
 * 見た目のための場所の決め方。場所は作らず、選んだ・指した場所を仮の場所（id は立ち寄りの id）で出す。
 * 登録済みの場所を選んだときは、その場所の表示を使う。
 */
private class PreviewPlaces(stops: List<StopView>, private val registeredPlaces: List<RegisteredPlace>, private val track: Track) : TrackEditPlaces {
  private val views = stops.associateTo(HashMap()) { PlaceId(it.place.id) to it.place }
  private val savedPlaceIds = views.keys.toSet()
  private val pending = HashSet<PlaceId>()
  private val wishes = HashMap<PlaceId, Boolean>()

  /** まとめて消えた立ち寄り → 残る立ち寄り。 */
  private val merged = HashMap<Uuid, Uuid>()

  override suspend fun onMerged(merge: StopMerge) {
    merge.absorbedIds.forEach { merged[it.value] = merge.survivorId.value }
  }

  /** [stopId] がまとめて消えていれば、残った立ち寄り。そうでなければ null。 */
  fun survivorOf(stopId: Uuid?): Uuid? {
    var current = merged[stopId] ?: return null
    while (true) current = merged[current] ?: return current
  }

  /** 名前を直した登録済みの場所の、直す前の名前。 */
  private val namesBefore = HashMap<PlaceId, String?>()

  fun viewOf(placeId: PlaceId): PlaceView = checkNotNull(views[placeId]) { "見た目の場所 ${placeId.value} が無い" }

  fun isPending(placeId: PlaceId): Boolean = placeId in pending

  /** 保存済みと違う旗。 */
  fun changedWishlistFlags(): Map<Uuid, WishlistFlag> = buildMap {
    for ((id, wished) in wishes) {
      val saved = registeredPlaces.firstOrNull { it.placeId == id.value }
      if (wished != (saved?.isWishlisted ?: false)) put(id.value, WishlistFlag.of(wished, saved?.fulfilledWishCount ?: 0))
    }
  }

  fun hasRenamedPlaces(): Boolean = namesBefore.any { (id, name) -> views[id]?.name != name }

  override fun renamePlace(target: StopPlaceTarget, placeId: PlaceId, name: PlaceName?) {
    val registered = target is StopPlaceTarget.Registered
    if (registered) {
      if (!exists(placeId)) return
      showRegistered(placeId)
    }
    val view = viewOf(placeId)
    if (registered && placeId !in namesBefore) namesBefore[placeId] = view.name
    views[placeId] = view.copy(name = name?.value)
  }

  override fun changeWish(target: StopPlaceTarget, placeId: PlaceId, wishlisted: Boolean) {
    if (target is StopPlaceTarget.Registered && !exists(placeId)) return
    wishes[placeId] = wishlisted
  }

  /**
   * 操作を 1 つ当てた後に、仮の場所の持ち主をそろえる。仮の場所の id は持ち主の立ち寄りの id なので、持ち主が消えた・ほかの場所へ
   * 移ったのに同じ場所の立ち寄りが残っていれば、残った立ち寄りの id に付け替える（保存のときに、残った立ち寄りの場所に読み替えられるように）。
   * 誰も使っていない仮の場所は忘れる。
   */
  fun settle() {
    for (id in pending.toList()) {
      val users = track.stops.filter { it.placeId == id }
      when {
        users.isEmpty() -> forget(id)
        users.none { it.id.value == id.value } -> handOver(id, users.first().id)
      }
    }
  }

  private fun handOver(from: PlaceId, owner: StopId) {
    val into = PlaceId(owner.value)
    views[into] = viewOf(from).copy(id = into.value)
    pending += into
    wishes[from]?.let { wishes[into] = it }
    track.repointPlace(from, into)
    forget(from)
  }

  private fun forget(id: PlaceId) {
    pending -= id
    views -= id
    wishes -= id
  }

  override suspend fun forReassign(stop: Stop, choice: StopPlaceChoice): PlaceId? = when (choice) {
    is StopPlaceChoice.Existing -> PlaceId(choice.placeId).takeIf { it != stop.placeId && exists(it) }?.also(::showRegistered)

    is StopPlaceChoice.Facility -> provisional(stop.id, name = null, choice.latitude, choice.longitude, choice.facility)

    is StopPlaceChoice.New -> {
      val at = choice.at ?: viewOf(stop.placeId).let { Coordinate(it.latitude, it.longitude) }
      provisional(stop.id, choice.name, at.latitude, at.longitude, facility = null)
    }
  }

  override suspend fun forNewStop(stop: NewStop): PlaceId? = when (val place = stop.place) {
    is NewStopPlace.Existing -> place.placeId.takeIf(::exists)?.also(::showRegistered)

    is NewStopPlace.Pointed -> provisional(stop.id, place.name?.value, place.at.latitude, place.at.longitude, place.facility)

    is NewStopPlace.Detected -> {
      val d = place.candidate.detected
      provisional(stop.id, name = null, d.latitude, d.longitude, place.candidate.googlePlaceId?.let { PickedFacility.Confirmed(it, place.candidate.name) }, googleName = place.candidate.name)
    }
  }

  /**
   * 選んだ場所がまだあるか（保存のときに無ければ飛ばすのと揃える）。登録済みの場所・保存済みの立ち寄りの場所と、
   * いま立ち寄りが使っている仮の場所（足した立ち寄りのピンを選んだ）。足してから消した立ち寄りの仮の場所は、もう無い。
   */
  private fun exists(placeId: PlaceId): Boolean = placeId in savedPlaceIds ||
    registeredPlaces.any { it.placeId == placeId.value } ||
    track.stops.any { it.placeId == placeId }

  /** 登録済みの場所を選んだ: 表示を引く（立ち寄りで出ている場所ならそれを、無ければ登録済みの場所の一覧から）。 */
  private fun showRegistered(placeId: PlaceId) {
    if (placeId in views) return
    val place = registeredPlaces.firstOrNull { it.placeId == placeId.value }
    views[placeId] = PlaceView(
      id = placeId.value,
      name = place?.name,
      latitude = place?.latitude ?: 0.0,
      longitude = place?.longitude ?: 0.0,
      note = null,
      googleName = null,
      googleAddress = null,
      category = null,
      googlePlaceId = null,
      createdAt = Date(0),
      updatedAt = Date(0),
    )
  }

  /** まだ無い場所（保存のときに寄せるか作る）。立ち寄りごとに 1 つ。 */
  private fun provisional(stopId: StopId, name: String?, latitude: Double, longitude: Double, facility: PickedFacility?, googleName: String? = facility?.name): PlaceId {
    val id = PlaceId(stopId.value)
    // もう自分の仮の場所がある立ち寄りを選び直した: 同じ場所のほかの立ち寄りは、今の場所のまま残す。前の場所の旗は引き継がない。
    track.stops.firstOrNull { it.placeId == id && it.id != stopId }?.let { handOver(id, it.id) }
    wishes -= id
    views[id] = PlaceView(
      id = id.value,
      name = name?.trim()?.ifEmpty { null },
      latitude = latitude,
      longitude = longitude,
      note = null,
      googleName = googleName,
      googleAddress = null,
      category = null,
      // 地図のアイコンで選んだ施設は、保存するまで API で確かめない（一覧で場所を保存した後と同じく、確かめるまで ID は無い）。
      googlePlaceId = (facility as? PickedFacility.Confirmed)?.googlePlaceId,
      createdAt = Date(0),
      updatedAt = Date(0),
    )
    pending += id
    return id
  }
}
