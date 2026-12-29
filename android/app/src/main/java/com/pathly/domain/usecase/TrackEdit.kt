package com.pathly.domain.usecase

import com.pathly.domain.photo.Photo
import com.pathly.domain.place.AllocatedPlace
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.FacilityToLink
import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.Priority
import com.pathly.domain.place.withoutLookup
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.Stop
import com.pathly.domain.track.StopMerge
import com.pathly.domain.track.Track
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 経路への編集 1 つ（→ docs/specs/screens.md の経路詳細・adr/0081）。経路詳細は操作をこの型の列で溜め、［保存］で
 * 最新の経路の集約に順に当てる（[TrackEditUseCase.saveEdits]）。画面に見せる姿も、同じ列を読み出しから組んだ集約に当てて作る。
 * どちらも [applyTo] を通るので、まとめられるか・期間の決まりは集約（[Track]）の 1 か所にしか無い。
 *
 * 立ち寄りは id で指す。対象の立ち寄りがもう無い（ほかで消された）操作は何もしない。記録中に検出で足された立ち寄りは、
 * 列のどの操作も指していないので、そのまま残る。選んだ登録済みの場所がもう無い（溜めている間に消された・まとめられた）操作も何もしない。
 *
 * 溜めている間に足した・選び直した立ち寄りの場所は、保存のときまで無い。画面はその場所を仮の場所（id は立ち寄りの id）で見せるので、
 * その仮の場所を選んだ操作（そのピンを押して足す・選び直す）は、場所の id に立ち寄りの id が入ってくる。当てるときは、
 * その立ち寄りの今の場所に読み替える（[resolveStopPlace]）。
 *
 * 立ち寄りの行から直す場所の名前・行きたいも同じ列に溜める（[RenamePlace]・[ChangeWish]）。場所は別の集約なので、書くのは
 * 経路の編集を全部当てた後（[AllocatingTrackEditPlaces.finish]）。
 */
sealed interface TrackEdit {
  /** 経路の名前（空なら未命名に戻す）。 */
  data class Rename(val name: String?) : TrackEdit

  /** お気に入りの付け外し。 */
  data class ChangeFavorite(val favorite: Boolean) : TrackEdit

  /** 立ち寄りのメモ（null で消す）。 */
  data class EditStopNote(val stopId: StopId, val note: Note?) : TrackEdit

  /** 立ち寄りの期間（GPS の点は触らない → adr/0024）。 */
  data class ChangeStopPeriod(val stopId: StopId, val period: StayPeriod) : TrackEdit

  /** 立ち寄りを消す（1 件でも複数でも）。 */
  data class RemoveStops(val stopIds: Set<StopId>) : TrackEdit

  /** 同じ場所の立ち寄りを 1 件にまとめる（まとめられなければ何もしない → [Track.mergeStops]）。 */
  data class MergeStops(val stopIds: Set<StopId>) : TrackEdit

  /** 立ち寄りの場所を選び直す（この訪問だけ）。 */
  data class ReassignStop(val stopId: StopId, val choice: StopPlaceChoice) : TrackEdit

  /** 立ち寄りを足す（地図で指して足すは 1 件、再解析の候補はまとめて足すので 1 つの操作で何件も）。 */
  data class AddStops(val stops: List<NewStop>) : TrackEdit

  /** 立ち寄りの行から、場所の名前を変える（null で未命名に戻す。その場所の全ての訪問に効く）。 */
  data class RenamePlace(val target: StopPlaceTarget, val name: PlaceName?) : TrackEdit

  /** 立ち寄りの行の旗で、場所の行きたいを付け外しする。反転ではなく、付けるか外すかの値で持つ。 */
  data class ChangeWish(val target: StopPlaceTarget, val wishlisted: Boolean) : TrackEdit

  /**
   * 写真を足す（画像は一時置き場にある → PhotoStore.stage）。立ち寄りの行から追加済みの写真も選んだときは、[movedIds] の指定を
   * [stopId] にする。写真は経路の集約ではないので [applyTo] は何もせず、[applyPhotoEdits] で当てる。
   */
  data class AddPhotos(val photos: List<Photo>, val movedIds: Set<Uuid> = emptySet(), val stopId: Uuid? = null) : TrackEdit

  /** 写真を外す。 */
  data class RemovePhoto(val photoId: Uuid) : TrackEdit

  /** 写真の立ち寄りの指定を変える（null で指定なし）。 */
  data class SetPhotoStop(val photoId: Uuid, val stopId: Uuid?) : TrackEdit
}

/** 経路の写真に [edits] を順に当てる（撮影時刻の順）。写真の操作でないものは飛ばす。 */
fun List<Photo>.applyPhotoEdits(edits: List<TrackEdit>): List<Photo> = edits.fold(this) { photos, edit ->
  when (edit) {
    // 保存した直後は、足した写真が相手にもう入っている（下書きを空にする前）ので、同じ id は足さない。
    is TrackEdit.AddPhotos -> photos.map { if (it.id in edit.movedIds) it.copy(stopId = edit.stopId) else it } +
      edit.photos.filterNot { added -> photos.any { it.id == added.id } }

    is TrackEdit.RemovePhoto -> photos.filterNot { it.id == edit.photoId }

    is TrackEdit.SetPhotoStop -> photos.map { if (it.id == edit.photoId) it.copy(stopId = edit.stopId) else it }

    else -> photos
  }
}.sortedBy { it.takenAt }

/** 立ち寄りの行から場所を直すときの、場所の指し方。 */
sealed interface StopPlaceTarget {
  /** もうある場所。 */
  data class Registered(val placeId: PlaceId) : StopPlaceTarget

  /** 保存のときに決まる場所（溜めている間に足した・選び直した立ち寄りの、その時点の場所）。 */
  data class OfStop(val stopId: StopId) : StopPlaceTarget
}

/**
 * 足す立ち寄り。[id] は足す前に振る（→ adr/0077）。溜めている間に、足した立ち寄りのメモ・期間を直す操作がこの id で指すため。
 */
data class NewStop(val id: StopId, val period: StayPeriod, val place: NewStopPlace)

/** 足す立ち寄りの場所。どの場所にするかの意図だけを持ち、場所は当てるときに決める（[TrackEditPlaces.forNewStop]）。 */
sealed interface NewStopPlace {
  /** 登録済みの場所（地図のマーカー・近接確認で「紐付け」）。作らない。 */
  data class Existing(val placeId: PlaceId) : NewStopPlace

  /**
   * 手で指した地点（地図の施設・空き地点・名前で検索した施設）。自分で選んだ場所として寄せるか作る（[PlaceAllocation.forUser]）。
   * [newPlace] なら近くに場所があっても寄せない（施設を選んだときは施設で寄せるので見ない）。
   */
  data class Pointed(val at: Coordinate, val name: PlaceName?, val facility: PickedFacility?, val newPlace: Boolean) : NewStopPlace

  /** 再解析の候補（検出した場所として寄せるか作る → [PlaceAllocation.forCandidate]）。 */
  data class Detected(val candidate: StopCandidate) : NewStopPlace

  companion object {
    /**
     * 「地図で指して足す」で指した場所。[facility] があれば施設の同一性で寄せ、地図の空き地点（[pointedOnMap]）は
     * 必ず新しい場所にする（見えている場所の近くの別の地点を指したとみなす → [AddManualStopUseCase]）。
     */
    fun manual(latitude: Double, longitude: Double, name: String?, facility: PickedFacility?, pointedOnMap: Boolean): Pointed = Pointed(
      at = Coordinate(latitude, longitude),
      name = PlaceName.of(name),
      facility = facility,
      newPlace = pointedOnMap && facility == null,
    )
  }
}

/**
 * 編集を当てるときに場所を決める相手。保存では Unit of Work の中で場所を確保し（[AllocatingTrackEditPlaces]）、
 * 画面の見た目では仮の場所を返す（場所はまだ作らない）。
 */
interface TrackEditPlaces {
  /** 立ち寄り [stop] の選び直し先。null なら付け替えない（今の場所のまま）。 */
  suspend fun forReassign(stop: Stop, choice: StopPlaceChoice): PlaceId?

  /** 足す立ち寄りの場所。null なら足さない（選んだ登録済みの場所がもう無い）。 */
  suspend fun forNewStop(stop: NewStop): PlaceId?

  /** 立ち寄りをまとめた後（行きたいの履歴を残る立ち寄りへ指し直す → adr/0065）。 */
  suspend fun onMerged(merge: StopMerge) = Unit

  /**
   * 立ち寄り [stopId] を足した・選び直した後。[picked] は選んだ場所の id（仮の場所なら持ち主の立ち寄りの id）。
   * 施設・地点など、寄せるか作るかを決める選び方なら null。
   */
  fun onPlaceChosen(stopId: StopId, picked: PlaceId?) = Unit

  /** 場所の名前を変える（[placeId] は [target] のいまの場所）。 */
  fun renamePlace(target: StopPlaceTarget, placeId: PlaceId, name: PlaceName?)

  /** 場所の行きたいを付ける・外す（[placeId] は [target] のいまの場所）。 */
  fun changeWish(target: StopPlaceTarget, placeId: PlaceId, wishlisted: Boolean)
}

/** この編集を [track] に当てる。当てられない（対象が無い・まとめられない・同じ値）ときは何もしない。 */
suspend fun TrackEdit.applyTo(track: Track, now: Instant, places: TrackEditPlaces) {
  when (this) {
    is TrackEdit.Rename -> track.rename(name, now)

    is TrackEdit.ChangeFavorite -> track.changeFavorite(favorite, now)

    is TrackEdit.EditStopNote -> track.editStopNote(stopId, note)

    is TrackEdit.ChangeStopPeriod -> track.changeStopPeriod(stopId, period)

    is TrackEdit.RemoveStops -> track.removeStops(stopIds)

    is TrackEdit.MergeStops -> track.mergeStops(stopIds)?.let { places.onMerged(it) }

    is TrackEdit.ReassignStop -> {
      val stop = track.stops.firstOrNull { it.id == stopId } ?: return
      val resolved = if (choice is StopPlaceChoice.Existing) StopPlaceChoice.Existing(track.resolveStopPlace(PlaceId(choice.placeId)).value) else choice
      val placeId = places.forReassign(stop, resolved) ?: return
      track.reassignStop(stopId, placeId)
      places.onPlaceChosen(stopId, picked = (choice as? StopPlaceChoice.Existing)?.let { PlaceId(it.placeId) })
    }

    is TrackEdit.AddStops -> stops.forEach { stop ->
      if (track.stops.any { it.id == stop.id }) return@forEach
      val resolved = (stop.place as? NewStopPlace.Existing)?.let { stop.copy(place = NewStopPlace.Existing(track.resolveStopPlace(it.placeId))) } ?: stop
      val placeId = places.forNewStop(resolved) ?: return@forEach
      track.addStop(placeId, stop.period, note = null, now, id = stop.id)
      places.onPlaceChosen(stop.id, picked = (stop.place as? NewStopPlace.Existing)?.placeId)
    }

    is TrackEdit.RenamePlace -> track.placeOf(target)?.let { places.renamePlace(target, it, name) }

    is TrackEdit.ChangeWish -> track.placeOf(target)?.let { places.changeWish(target, it, wishlisted) }

    is TrackEdit.AddPhotos, is TrackEdit.RemovePhoto, is TrackEdit.SetPhotoStop -> Unit
  }
}

private fun Track.placeOf(target: StopPlaceTarget): PlaceId? = when (target) {
  is StopPlaceTarget.Registered -> target.placeId
  is StopPlaceTarget.OfStop -> stops.firstOrNull { it.id == target.stopId }?.placeId
}

/**
 * 画面が仮の場所として見せている場所（id がこの経路の立ち寄りの id）を、その立ち寄りの今の場所に読み替える。
 * 登録済みの場所の id はそのまま返す。
 */
internal fun Track.resolveStopPlace(placeId: PlaceId): PlaceId = stops.firstOrNull { it.id.value == placeId.value }?.placeId ?: placeId

/**
 * 保存のときの場所の決め方（Unit of Work の中で確保する。→ docs/specs/stops.md の「場所を選ぶシート」・「手で直す」）。
 * 経路詳細の保存・記録画面のすぐ入る操作（[StopEditUseCase]・[AddManualStopUseCase]）で同じものを使う。
 *
 * @param facilities 選んだ施設を、Unit of Work に入る前に API で確かめた結果（[resolveFacilities]）。無い施設は、確かめずに分かる範囲で付ける。
 */
internal class AllocatingTrackEditPlaces(
  private val scope: UnitOfWorkScope,
  private val allocation: PlaceAllocation,
  private val places: PlaceRepository,
  private val facilities: Map<PickedFacility, FacilityToLink> = emptyMap(),
) : TrackEditPlaces {
  /** この保存で新しく作った場所（後の操作で使われなくなったら [finish] で消す）。 */
  private val created = LinkedHashSet<PlaceId>()

  /**
   * 行から直した場所。保存のときに決まる場所は、既存の場所に寄ることがあるので、寄った先の場所とは別に（確保 1 回ごとに）持つ。
   * 立ち寄りが消えた・ほかの場所へ移ったら、その確保に付けた値を、寄った先に書かずに捨てるため。
   */
  private sealed interface EditedPlace {
    data class Registered(val placeId: PlaceId) : EditedPlace

    data class Chosen(val number: Int) : EditedPlace
  }

  /** 溜めている間に足した・選び直した立ち寄りの、場所の確保（仮の場所を選んだ立ち寄りは、持ち主と同じもの）。 */
  private val chosen = HashMap<StopId, EditedPlace.Chosen>()
  private var chosenCount = 0

  // 名前・行きたいは、最後の値だけを [finish] で書く（古い順）。途中の値を書くと、旗を外して付け直しただけで、いまの行きたいの
  // 優先度・入れた日時が失われるため。
  private val names = LinkedHashMap<EditedPlace, PlaceName?>()
  private val wishes = LinkedHashMap<EditedPlace, Boolean>()

  override suspend fun forReassign(stop: Stop, choice: StopPlaceChoice): PlaceId? = when (choice) {
    // 今の場所のまま（シートの既定）なら何もしない。検出の場所を自分で選んだ印にすると、使われなくなったときに回収されなくなるため。
    is StopPlaceChoice.Existing -> {
      val placeId = PlaceId(choice.placeId)
      when {
        placeId == stop.placeId -> null
        scope.load(places, placeId) == null -> null
        else -> allocation.forExisting(scope, placeId).placeId
      }
    }

    // 施設を選んだ: 施設の同一性で寄せ、無ければ施設の座標で作る。
    is StopPlaceChoice.Facility -> allocation.forUser(
      scope,
      anchor = Coordinate(choice.latitude, choice.longitude),
      facility = toLink(choice.facility),
      name = null,
      newPlace = false,
      markResolved = true,
    ).remember()

    // 新しい場所: 近くに場所があっても寄せない。地点は指した地点、無ければ前の場所のアンカー。名前が無ければ、検出の立ち寄りと同じく
    // 後で自動で名前を引けるように解決の記録を付けない。
    is StopPlaceChoice.New -> {
      val anchor = choice.at ?: checkNotNull(scope.load(places, stop.placeId)) { "立ち寄りの場所 ${stop.placeId.value} が無い" }.anchor
      allocation.forUser(scope, anchor, facility = null, PlaceName.of(choice.name), newPlace = true, markResolved = choice.decidedByUser).remember()
    }
  }

  override suspend fun forNewStop(stop: NewStop): PlaceId? = when (val place = stop.place) {
    is NewStopPlace.Existing -> place.placeId.takeIf { scope.load(places, it) != null }

    // 手で足す立ち寄りは自分で選んだ場所。解決の記録も付けて、以後の自動の名前の解決（記録中のライブ検出）で近くの別の施設名に
    // 上書きされないようにする（名前なしで足したときも未命名のまま保つ）。
    is NewStopPlace.Pointed -> allocation.forUser(scope, place.at, place.facility?.let(::toLink), place.name, place.newPlace, markResolved = true).remember()

    // 候補は検出時に施設まで引けていることがある。分かっているなら施設の同一性で寄せる（座標だけだと、同じ施設の別の位置で作った場所が
    // 30m を外れて 2 つ目になる → adr/0025）。作るときのアンカーは検出した重心（施設の代表点は表示用 → adr/0023）。
    is NewStopPlace.Detected -> {
      val d = place.candidate.detected
      allocation.forCandidate(scope, Coordinate(d.latitude, d.longitude), place.candidate.toFacilityLink(), namedAfter = place.candidate.namedAfter?.let(::PlaceId)).remember()
    }
  }

  override fun onPlaceChosen(stopId: StopId, picked: PlaceId?) {
    // 仮の場所を選んだら持ち主と同じ確保。登録済みの場所を選んだら、もう確保した場所ではない。
    val place = if (picked == null) EditedPlace.Chosen(chosenCount++) else chosen[StopId(picked.value)]
    if (place != null) chosen[stopId] = place else chosen.remove(stopId)
  }

  override fun renamePlace(target: StopPlaceTarget, placeId: PlaceId, name: PlaceName?) {
    val place = editedPlace(target, placeId)
    names.remove(place)
    names[place] = name
  }

  override fun changeWish(target: StopPlaceTarget, placeId: PlaceId, wishlisted: Boolean) {
    val place = editedPlace(target, placeId)
    wishes.remove(place)
    wishes[place] = wishlisted
  }

  private fun editedPlace(target: StopPlaceTarget, placeId: PlaceId): EditedPlace = (target as? StopPlaceTarget.OfStop)?.let { chosen[it.stopId] } ?: EditedPlace.Registered(placeId)

  /**
   * 全部の操作を当てて [track] を保存した後の、場所の後始末。使われなかった場所を消し（[discardUnused]）、場所の名前・行きたいを書く。
   * 直した項目だけを書くので、溜めている間にほかの画面で直されたほかの項目は残る。場所がもう無ければ飛ばす。
   */
  suspend fun finish(track: Track, now: Instant, placeStops: PlaceStopsQueries) {
    discardUnused(track)
    val newNames = names.byPlaceId(track) { it == null }
    val newWishes = wishes.byPlaceId(track) { !it }
    for (id in newNames.keys + newWishes.keys) {
      val place = scope.load(places, id) ?: continue
      if (id in newNames) place.rename(newNames[id], now)
      newWishes[id]?.let { place.setWish(it, placeStops.loadStopsOf(id), now) }
      scope.save(places, place)
    }
  }

  /**
   * 場所の id ごとの最後の値。確保した場所をもうどの立ち寄りも使っていなければ捨てる。確保が既存の場所に寄っていたら、空にする・外す
   * （[clears]）は書かない（画面で見せていない今の値を消さないため）。
   */
  private fun <T> Map<EditedPlace, T>.byPlaceId(track: Track, clears: (T) -> Boolean): Map<PlaceId, T> = buildMap {
    for ((place, value) in this@byPlaceId) {
      when (place) {
        is EditedPlace.Registered -> put(place.placeId, value)

        is EditedPlace.Chosen -> {
          val id = track.stops.firstOrNull { chosen[it.id] == place }?.placeId ?: continue
          if (!clears(value) || id in created) put(id, value)
        }
      }
    }
  }

  /**
   * 旗の値にする。立ち寄りの変化に合わせる見直し（ポリシー）はこの後に走るので、ここで先に済ませる。後に任せると、立ち寄りを消して
   * 戻った前の回の行きたいが、外した旗をまた付けてしまう。付けるときは、もう行きたいならそのまま（優先度も入れた日時も変えない）。
   */
  private fun Place.setWish(wishlisted: Boolean, stops: PlaceStops, now: Instant) {
    if (wishlisted) {
      if (wish != null) return
      reconcileWithStops(stops, now)
      addWish(Priority.MEDIUM, now)
    } else {
      removeWish()
      reconcileWithStops(stops, now)
      removeWish()
    }
  }

  /**
   * この保存で作ったのに、全部の操作を当てた後でどの立ち寄りも使っていない場所を消す（足してから消した・選び直してからまた選び直した）。
   * 自分で作った場所は自動の回収（使われなくなった検出の場所）に入らないので、ここで消さないと場所の一覧に残る。
   */
  private suspend fun discardUnused(track: Track) {
    val used = track.stops.mapTo(HashSet()) { it.placeId }
    // この保存で作った場所なので、ほかの経路の立ち寄り・計画からは使われていない。行きたいなどが付いていれば残す（discardIfUnused）。
    created.filterNot { it in used }.forEach { id ->
      val place = scope.load(places, id) ?: return@forEach
      if (place.discardIfUnused(PlaceStops.NONE, inPlan = false)) scope.delete(places, place)
    }
  }

  private fun toLink(facility: PickedFacility): FacilityToLink = facilities[facility] ?: facility.withoutLookup()

  private fun AllocatedPlace.remember(): PlaceId = placeId.also { if (created) this@AllocatingTrackEditPlaces.created += it }

  // 行きたいの見直し（ポリシー）より先に指し直す。見直しに任せると、後の回がある回は履歴から消えてしまう。
  override suspend fun onMerged(merge: StopMerge) {
    val place = scope.load(places, merge.placeId) ?: return
    if (place.repointFulfillments(merge.absorbedIds, merge.survivorId)) scope.save(places, place)
  }
}

/**
 * [edits] で選んだ施設を API で確かめる（通信するので Unit of Work の外で呼ぶ → [AllocatingTrackEditPlaces]）。
 * 電波が弱いと 1 件ごとに長く待つので、全部で [FACILITIES_TIMEOUT_MS] までにする。間に合わなかった施設は結果に入れない（後で確かめる）。
 */
internal suspend fun PickedFacilityResolver.resolveFacilities(edits: List<TrackEdit>): Map<PickedFacility, FacilityToLink> {
  val picked = edits.flatMap { it.pickedFacilities() }.distinct()
  val resolved = mutableMapOf<PickedFacility, FacilityToLink>()
  withTimeoutOrNull(FACILITIES_TIMEOUT_MS) {
    for (facility in picked) resolved[facility] = resolve(facility)
  }
  return resolved
}

private const val FACILITIES_TIMEOUT_MS = 10_000L

private fun TrackEdit.pickedFacilities(): List<PickedFacility> = when (this) {
  is TrackEdit.ReassignStop -> listOfNotNull((choice as? StopPlaceChoice.Facility)?.facility)
  is TrackEdit.AddStops -> stops.mapNotNull { (it.place as? NewStopPlace.Pointed)?.facility }
  else -> emptyList()
}

/** 検出の候補が持つ施設（検出のときに引いたもの）。施設が分かっていなければ null。 */
private fun StopCandidate.toFacilityLink(): FacilityLink? = googlePlaceId?.let { id ->
  FacilityLink(
    googlePlaceId = id,
    name = name,
    address = address,
    category = category,
    coordinate = googleLatitude?.let { lat -> googleLongitude?.let { lng -> Coordinate(lat, lng) } },
  )
}
