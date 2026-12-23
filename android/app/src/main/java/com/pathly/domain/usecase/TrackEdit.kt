package com.pathly.domain.usecase

import com.pathly.domain.place.AllocatedPlace
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceStops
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
import java.time.Instant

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
  data class Pointed(val at: Coordinate, val name: PlaceName?, val facility: FacilityLink?, val newPlace: Boolean) : NewStopPlace

  /** 再解析の候補（検出した場所として寄せるか作る → [PlaceAllocation.forCandidate]）。 */
  data class Detected(val candidate: StopCandidate) : NewStopPlace

  companion object {
    /**
     * 「地図で指して足す」で指した場所。施設（[googlePlaceId] あり）は施設の同一性で寄せ、地図の空き地点（[pointedOnMap]）は
     * 必ず新しい場所にする（見えている場所の近くの別の地点を指したとみなす → [AddManualStopUseCase]）。
     */
    fun manual(latitude: Double, longitude: Double, name: String?, googlePlaceId: String?, googleName: String?, pointedOnMap: Boolean): Pointed = Pointed(
      at = Coordinate(latitude, longitude),
      name = PlaceName.of(name),
      facility = googlePlaceId?.let { FacilityLink(googlePlaceId = it, name = googleName) },
      newPlace = pointedOnMap && googlePlaceId == null,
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
    }

    is TrackEdit.AddStops -> stops.forEach { stop ->
      if (track.stops.any { it.id == stop.id }) return@forEach
      val resolved = (stop.place as? NewStopPlace.Existing)?.let { stop.copy(place = NewStopPlace.Existing(track.resolveStopPlace(it.placeId))) } ?: stop
      val placeId = places.forNewStop(resolved) ?: return@forEach
      track.addStop(placeId, stop.period, note = null, now, id = stop.id)
    }
  }
}

/**
 * 画面が仮の場所として見せている場所（id がこの経路の立ち寄りの id）を、その立ち寄りの今の場所に読み替える。
 * 登録済みの場所の id はそのまま返す。
 */
internal fun Track.resolveStopPlace(placeId: PlaceId): PlaceId = stops.firstOrNull { it.id.value == placeId.value }?.placeId ?: placeId

/**
 * 保存のときの場所の決め方（Unit of Work の中で確保する。→ docs/specs/stops.md の「場所を選ぶシート」・「手で直す」）。
 * 経路詳細の保存・記録画面のすぐ入る操作（[StopEditUseCase]・[AddManualStopUseCase]）で同じものを使う。
 */
internal class AllocatingTrackEditPlaces(
  private val scope: UnitOfWorkScope,
  private val allocation: PlaceAllocation,
  private val places: PlaceRepository,
) : TrackEditPlaces {
  /** この保存で新しく作った場所（後の操作で使われなくなったら [discardUnused] で消す）。 */
  private val created = LinkedHashSet<PlaceId>()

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
      facility = FacilityLink(googlePlaceId = choice.googlePlaceId, name = choice.name),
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
    is NewStopPlace.Pointed -> allocation.forUser(scope, place.at, place.facility, place.name, place.newPlace, markResolved = true).remember()

    // 候補は検出時に施設まで引けていることがある。分かっているなら施設の同一性で寄せる（座標だけだと、同じ施設の別の位置で作った場所が
    // 30m を外れて 2 つ目になる → adr/0025）。作るときのアンカーは検出した重心（施設の代表点は表示用 → adr/0023）。
    is NewStopPlace.Detected -> {
      val d = place.candidate.detected
      allocation.forCandidate(scope, Coordinate(d.latitude, d.longitude), place.candidate.toFacilityLink()).remember()
    }
  }

  /**
   * この保存で作ったのに、全部の操作を当てた後でどの立ち寄りも使っていない場所を消す（足してから消した・選び直してからまた選び直した）。
   * 自分で作った場所は自動の回収（使われなくなった検出の場所）に入らないので、ここで消さないと場所の一覧に残る。
   */
  suspend fun discardUnused(track: Track) {
    val used = track.stops.mapTo(HashSet()) { it.placeId }
    // この保存で作った場所なので、ほかの経路の立ち寄り・計画からは使われていない。行きたいなどが付いていれば残す（discardIfUnused）。
    created.filterNot { it in used }.forEach { id ->
      val place = scope.load(places, id) ?: return@forEach
      if (place.discardIfUnused(PlaceStops.NONE, inPlan = false)) scope.delete(places, place)
    }
  }

  private fun AllocatedPlace.remember(): PlaceId = placeId.also { if (created) this@AllocatingTrackEditPlaces.created += it }

  // 行きたいの見直し（ポリシー）より先に指し直す。見直しに任せると、後の回がある回は履歴から消えてしまう。
  override suspend fun onMerged(merge: StopMerge) {
    val place = scope.load(places, merge.placeId) ?: return
    if (place.repointFulfillments(merge.absorbedIds, merge.survivorId)) scope.save(places, place)
  }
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
