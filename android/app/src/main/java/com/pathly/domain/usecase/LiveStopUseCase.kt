package com.pathly.domain.usecase

import com.pathly.domain.place.AllocatedPlace
import com.pathly.domain.place.FacilityLink
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.query.NearbyPlace
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.recording.Recording
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlaceName
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.util.Logger
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 記録中の「立ち寄り中」を、記録画面・経路の詳細から手で直す（→ docs/specs/stops.md の「今ここを立ち寄り」・docs/specs/recording.md）。
 * 決まりは記録中の集約（[Recording]）にある。どれも記録中でなければ何もしない。立ち寄り中の表示は `RecordingQueries` から流れる。
 */
@Singleton
class LiveStopUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val recordings: RecordingRepository,
  private val allocation: PlaceAllocation,
  private val allocationQueries: PlaceAllocationQueries,
) {

  private val logger = Logger("LiveStopUseCase")

  /**
   * 「今ここを立ち寄り」: その場で立ち寄り中を始める（3 分待たない）。到着は [arrivalTime]。押した地点（[anchorLatitude]・[anchorLongitude]）から
   * 検出と同じ半径の外に出たら確定する。すでに立ち寄り中なら、到着はそのままに場所だけ選び直す。
   *
   * 場所はシートで選んだ 1 つ（[place]）で決め、近くの場所に黙って寄せない:
   * - [LiveStopPlace.Existing]: その場所（作らない・名前を変えない）。今の立ち寄り中の場所のままなら何も変えない。
   * - [LiveStopPlace.Facility]: 施設の同一性で寄せ、無ければ施設の座標で作る（[PlaceAllocation.forUser]）。
   * - [LiveStopPlace.New]: 近くに場所があっても必ず押した地点に新しく作り、名前はその場所に付く。名前が無ければ、検出の立ち寄りと同じく
   *   後で自動で名前を引けるように解決の記録を付けない。
   *
   * この立ち寄り中のために場所を新しく作ったかは、確保の結果で集約に渡す（選び直す・やめるときに片付ける）。
   */
  suspend fun start(
    trackId: Uuid,
    anchorLatitude: Double,
    anchorLongitude: Double,
    arrivalTime: Date,
    place: LiveStopPlace,
  ) {
    unitOfWork.run {
      val recording = load(recordings, TrackId(trackId)) ?: return@run
      val allocated = when (place) {
        // 今の立ち寄り中の場所のまま（選び直しの既定）なら、何も変えない。検出の立ち寄り中のために作った場所を
        // 自分で選んだ印（USER）にすると、やめたときに片付かなくなるため。
        is LiveStopPlace.Existing -> if (PlaceId(place.placeId) == recording.currentStay?.placeId) {
          AllocatedPlace(PlaceId(place.placeId), created = false)
        } else {
          allocation.forExisting(this, PlaceId(place.placeId))
        }

        is LiveStopPlace.Facility -> allocation.forUser(
          this,
          anchor = Coordinate(place.latitude, place.longitude),
          facility = FacilityLink(googlePlaceId = place.googlePlaceId, name = place.name),
          name = null,
          newPlace = false,
          markResolved = true,
        )

        is LiveStopPlace.New -> {
          val placeName = PlaceName.of(place.name)
          allocation.forUser(
            this,
            anchor = Coordinate(anchorLatitude, anchorLongitude),
            facility = null,
            name = placeName,
            newPlace = true,
            markResolved = placeName != null,
          )
        }
      }
      recording.startStay(allocated.placeId, allocated.created, Coordinate(anchorLatitude, anchorLongitude), arrivalTime.toInstant())
      save(recordings, recording)
      logger.i("Started live stop (place ${allocated.placeId.value}) for track $trackId")
    }
  }

  /**
   * 「今ここを立ち寄り」のシートで既定に選んでおく、近くの登録済みの場所（[latitude]・[longitude] から 30m 以内）。
   * 座標で寄せるときと同じ半径・同じ順（先に作った順）で、先頭が今までなら黙って寄せていた先。
   */
  suspend fun nearbyPlaces(latitude: Double, longitude: Double): List<NearbyPlace> = allocationQueries.loadPlacesWithin(Coordinate(latitude, longitude), PlaceAllocation.SAME_PLACE_RADIUS_METERS)

  /** 立ち寄り中のメモを付ける・直す（空なら消す）。確定した立ち寄りに入る。 */
  suspend fun editNote(trackId: Uuid, note: String?) = edit(trackId) { it.editStayNote(Note.of(note)) }

  /** 立ち寄り中の到着時刻を直す（滞在の始まり）。出発は離れたときに決まるので直さない。 */
  suspend fun editArrival(trackId: Uuid, arrivalTime: Date) = edit(trackId) { it.editStayArrival(arrivalTime.toInstant()) }

  /** 立ち寄り中をやめる（誤検知の取り消し）。その場を離れるまで同じ滞在を立ち寄りにしない。 */
  suspend fun dismiss(trackId: Uuid) {
    edit(trackId) { it.dismissStay() }
    logger.i("Dismissed live stop for track $trackId")
  }

  private suspend fun edit(trackId: Uuid, change: (Recording) -> Unit) {
    unitOfWork.run {
      val recording = load(recordings, TrackId(trackId)) ?: return@run
      change(recording)
      save(recordings, recording)
    }
  }
}

/**
 * 「今ここを立ち寄り」のシートで選んだ場所（どれか 1 つ。混ぜない → docs/specs/stops.md の「今ここを立ち寄り」）。
 */
sealed interface LiveStopPlace {
  /** 登録済みの場所（30m 以内の候補・立ち寄り中の今の場所）。 */
  data class Existing(val placeId: Uuid) : LiveStopPlace

  /** 施設の候補（近くの施設・名前で検索）。座標は施設のもの。 */
  data class Facility(val googlePlaceId: String, val name: String?, val latitude: Double, val longitude: Double) : LiveStopPlace

  /** 新しい場所（名前は任意）。近くに場所があっても寄せない。 */
  data class New(val name: String?) : LiveStopPlace
}
