package com.pathly.domain.usecase

import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.query.RegisteredPlace
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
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
 * 足すのは Unit of Work の中で、場所を決める（[PlaceAllocation]）→ 経路の集約に立ち寄りを足して保存する。行きたいの見直しは、集約が出す
 * `StopsChanged` を受けたポリシーが行う。
 */
@Singleton
class AddManualStopUseCase @Inject constructor(
  private val placeQueries: PlaceQueries,
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val allocation: PlaceAllocation,
  private val clock: Clock,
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
   * 立ち寄りを追加する。近接確認の要否まで含めて判断する。
   *
   * - POI（[googlePlaceId] あり）は施設の同一性で同定するので確認しない
   * - 近くの既存のうち、地図に見えているもの（[isShownOnMap] が true）は、ユーザーがその目で見たうえで
   *   地点を指しているので確認しない
   * - 見えていないもの（表示 OFF、または地図の絞り込みで隠れている）が近くにあれば、最寄りのそれを
   *   [AddResult.NearbyFound] で返して判断を委ねる（同じ場所の重複登録を防ぐ）
   *
   * 確認を通ったあと、[pointedOnMap]（地図の空き地点を指した）なら**必ず新しい場所を作る**（場所の登録
   * [PlaceEditUseCase.registerWithNearbyCheck] と同じ。見えている場所の近くの別の地点を指したとみなす）。
   * 既存の場所にしたいときはそのマーカーを押す（[addForExistingPlace]）。「今ここ」（現在地）は GPS の誤差があるので、
   * これまでどおり 30m 以内の既存の場所に寄せる（自動検出の立ち寄りと同じ）。
   */
  suspend fun addWithNearbyCheck(
    trackId: Uuid,
    latitude: Double,
    longitude: Double,
    arrivalTime: Date,
    departureTime: Date,
    name: String?,
    googlePlaceId: String?,
    isShownOnMap: (RegisteredPlace) -> Boolean,
    googleName: String? = null,
    pointedOnMap: Boolean = false,
  ): AddResult {
    if (googlePlaceId == null) {
      placeQueries.loadNearbyPlaces(latitude, longitude)
        .firstOrNull { !isShownOnMap(it) }
        ?.let { return AddResult.NearbyFound(it) }
    }
    val stopId = addStop(trackId, arrivalTime, departureTime) {
      // 施設（googlePlaceId あり）は施設の同一性で寄せるので、新規にはしない。
      placeForManualStop(
        latitude,
        longitude,
        name,
        googlePlaceId?.let { FacilityLink(googlePlaceId = it, name = googleName) },
        newPlace = pointedOnMap && googlePlaceId == null,
      )
    }
    return AddResult.Added(stopId)
  }

  /** 近接確認で「新規で追加」を選んだとき。座標同定せず必ず新しい場所を作る。 */
  suspend fun addAsNew(
    trackId: Uuid,
    latitude: Double,
    longitude: Double,
    arrivalTime: Date,
    departureTime: Date,
    name: String?,
  ): AddResult.Added = AddResult.Added(
    addStop(trackId, arrivalTime, departureTime) {
      placeForManualStop(latitude, longitude, name, facility = null, newPlace = true)
    },
  )

  /**
   * 既存の場所にこの訪問を紐付ける（新しい場所は作らない）。
   * 近接確認で「紐付け」を選んだときと、地図の登録済みマーカーから追加したときに使う。
   */
  suspend fun addForExistingPlace(
    trackId: Uuid,
    placeId: Uuid,
    arrivalTime: Date,
    departureTime: Date,
  ): AddResult.Added = AddResult.Added(addStop(trackId, arrivalTime, departureTime) { PlaceId(placeId) })

  /**
   * 手で足す立ち寄りの場所（自分で選んだ場所 → [PlaceAllocation.forUser]）。名前・施設を付け、解決の記録も付けて、
   * 以後の自動の名前の解決（記録中のライブ検出）で近くの別の施設名に上書きされないようにする（名前なしで足したときも未命名のまま保つ）。
   */
  private suspend fun UnitOfWorkScope.placeForManualStop(latitude: Double, longitude: Double, name: String?, facility: FacilityLink?, newPlace: Boolean): PlaceId = allocation.forUser(
    this,
    anchor = Coordinate(latitude, longitude),
    facility = facility,
    name = PlaceName.of(name),
    newPlace = newPlace,
    markResolved = true,
  ).placeId

  /**
   * Unit of Work の中で場所を決め（[placeOf]）、経路に立ち寄りを足して保存し、足した立ち寄りの id を返す。
   * 到着が出発より後なら作れない（[StayPeriod]）。経路が無ければ例外（画面が持つ経路が消えた）。
   */
  private suspend fun addStop(trackId: Uuid, arrivalTime: Date, departureTime: Date, placeOf: suspend UnitOfWorkScope.() -> PlaceId): Uuid {
    val period = StayPeriod.of(arrivalTime, departureTime)
    val id = TrackId(trackId)
    return unitOfWork.run {
      val track = checkNotNull(load(tracks, id)) { "経路 $trackId が無い" }
      val before = track.stops.mapNotNull { it.id }.toSet()
      val placeId = placeOf()
      track.addStop(placeId, period, note = null, clock.instant())
      save(tracks, track)
      // 足した立ち寄りの id は保存で決まるので、読み直して新しい 1 件を取る。
      val stopId = checkNotNull(load(tracks, id)).stops.mapNotNull { it.id }.single { it !in before }
      logger.i("Added manual stop ${stopId.value} (place ${placeId.value}) for track $trackId")
      stopId.value
    }
  }
}
