package com.pathly.domain.usecase

import com.pathly.domain.place.PickedFacility
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import java.time.Clock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 手動で立ち寄り（訪問）を追加する手順。
 *
 * 「近くに既存の場所があれば紐付けるか確認する」という判断が、記録画面と経路詳細の
 * Composable にそれぞれ書かれていた（保留内容を持つ private data class も別々に定義されていた）。
 * 場所登録側（[PlaceEditUseCase.registerWithNearbyCheck]）と同じ形でここに集約する。
 *
 * 聞くか（[findHiddenNearby]）と足す（[add]）は分けてある。経路詳細は聞いたあと足さずに溜め、［保存］でまとめて足すため
 * （→ [TrackEdit]）。足すのは Unit of Work の中で、場所を決める（[AllocatingTrackEditPlaces]）→ 経路の集約に立ち寄りを足して保存する。
 * 行きたいの見直しは、集約が出す `StopsChanged` を受けたポリシーが行う。
 */
@Singleton
class AddManualStopUseCase @Inject constructor(
  private val placeQueries: PlaceQueries,
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val places: PlaceRepository,
  private val allocation: PlaceAllocation,
  private val clock: Clock,
  private val facilities: PickedFacilityResolver,
) {

  private val logger = Logger("AddManualStopUseCase")

  /** 追加の結果。 */
  sealed interface AddResult {
    /** 追加できた。 */
    data class Added(val stopId: Uuid) : AddResult

    /**
     * 近く（検出半径）に既存の場所が見つかったので、まだ追加していない。
     * 紐付けるか新規で作るかをユーザーに選ばせ、[addForExistingPlace] か [addAsNew] を呼ぶ。
     */
    data class NearbyFound(val nearby: RegisteredPlace) : AddResult
  }

  /**
   * 地点に立ち寄りを足す前に聞く、近くの見えていない場所（[addWithNearbyCheck] の判断）。聞かなくてよければ null。
   *
   * - 施設（[facility] あり）は施設の同一性で同定するので確認しない
   * - 近くの既存のうち、地図に見えているもの（[isShownOnMap] が true）は、ユーザーがその目で見たうえで
   *   地点を指しているので確認しない
   * - 見えていないもの（表示 OFF、または地図の絞り込みで隠れている）が近くにあれば、最寄りのそれを返して判断を委ねる
   *   （同じ場所の重複登録を防ぐ）
   */
  suspend fun findHiddenNearby(latitude: Double, longitude: Double, facility: PickedFacility?, isShownOnMap: (RegisteredPlace) -> Boolean): RegisteredPlace? {
    if (facility != null) return null
    return placeQueries.loadNearbyPlaces(latitude, longitude).firstOrNull { !isShownOnMap(it) }
  }

  /**
   * 立ち寄りを追加する。近接確認の要否まで含めて判断する（[findHiddenNearby]）。
   *
   * 確認を通ったあと、[pointedOnMap]（地図の空き地点を指した）なら**必ず新しい場所を作る**（場所の登録
   * [PlaceEditUseCase.registerWithNearbyCheck] と同じ。見えている場所の近くの別の地点を指したとみなす）。
   * 既存の場所にしたいときはそのマーカーを押す（[addForExistingPlace]）。そうでなければ（名前で検索した施設など）、
   * これまでどおり 30m 以内の既存の場所に寄せる（自動検出の立ち寄りと同じ）。
   */
  suspend fun addWithNearbyCheck(
    trackId: Uuid,
    latitude: Double,
    longitude: Double,
    arrivalTime: Date,
    departureTime: Date,
    name: String?,
    facility: PickedFacility?,
    isShownOnMap: (RegisteredPlace) -> Boolean,
    pointedOnMap: Boolean = false,
  ): AddResult {
    findHiddenNearby(latitude, longitude, facility, isShownOnMap)?.let { return AddResult.NearbyFound(it) }
    val place = NewStopPlace.manual(latitude, longitude, name, facility, pointedOnMap)
    return AddResult.Added(add(trackId, newStop(arrivalTime, departureTime, place)))
  }

  /** 近接確認で「新規で追加」を選んだとき。座標同定せず必ず新しい場所を作る。 */
  suspend fun addAsNew(
    trackId: Uuid,
    latitude: Double,
    longitude: Double,
    arrivalTime: Date,
    departureTime: Date,
    name: String?,
  ): AddResult.Added {
    val place = NewStopPlace.Pointed(Coordinate(latitude, longitude), PlaceName.of(name), facility = null, newPlace = true)
    return AddResult.Added(add(trackId, newStop(arrivalTime, departureTime, place)))
  }

  /**
   * 既存の場所にこの訪問を紐付ける（新しい場所は作らない）。
   * 近接確認で「紐付け」を選んだときと、地図の登録済みマーカーから追加したときに使う。
   */
  suspend fun addForExistingPlace(
    trackId: Uuid,
    placeId: Uuid,
    arrivalTime: Date,
    departureTime: Date,
  ): AddResult.Added = AddResult.Added(add(trackId, newStop(arrivalTime, departureTime, NewStopPlace.Existing(PlaceId(placeId)))))

  /**
   * Unit of Work の中で場所を決め、経路に立ち寄り [stop] を足して保存し、足した立ち寄りの id を返す。
   * 経路が無ければ例外（画面が持つ経路が消えた）。
   */
  suspend fun add(trackId: Uuid, stop: NewStop): Uuid {
    val edit = TrackEdit.AddStops(listOf(stop))
    val resolved = facilities.resolveFacilities(listOf(edit))
    return unitOfWork.run {
      val track = checkNotNull(load(tracks, TrackId(trackId))) { "経路 $trackId が無い" }
      edit.applyTo(track, clock.instant(), AllocatingTrackEditPlaces(this, allocation, places, resolved))
      // 選んだ登録済みの場所が、選んでいる間に消された（まとめられた）ときは足さずに失敗にする。
      val added = checkNotNull(track.stops.firstOrNull { it.id == stop.id }) { "立ち寄り ${stop.id.value} の場所が無い" }
      save(tracks, track)
      logger.i("Added manual stop ${stop.id.value} (place ${added.placeId.value}) for track $trackId")
      stop.id.value
    }
  }

  /** 到着が出発より後なら作れない（[StayPeriod]）。 */
  private fun newStop(arrivalTime: Date, departureTime: Date, place: NewStopPlace): NewStop = NewStop(StopId.new(), StayPeriod.of(arrivalTime, departureTime), place)
}
