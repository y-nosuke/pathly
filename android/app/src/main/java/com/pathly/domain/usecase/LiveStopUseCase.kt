package com.pathly.domain.usecase

import com.pathly.domain.place.AllocatedPlace
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.withoutLookup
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
) {

  private val logger = Logger("LiveStopUseCase")

  /**
   * 「今ここを立ち寄り」: その場で立ち寄り中を始める（3 分待たない）。到着は [arrivalTime]。押した地点（[anchorLatitude]・[anchorLongitude]）から
   * 検出と同じ半径の外に出たら確定する。すでに立ち寄り中なら、到着はそのままに場所だけ選び直す。
   *
   * 場所はシートで選んだ 1 つ（[place]）で決め、近くの場所に黙って寄せない:
   * - [StopPlaceChoice.Existing]: その場所（作らない・名前を変えない）。今の立ち寄り中の場所のままなら何も変えない。
   * - [StopPlaceChoice.Facility]: 施設の同一性で寄せ、無ければ施設の座標で作る（[PlaceAllocation.forUser]）。
   * - [StopPlaceChoice.New]: 近くに場所があっても必ず押した地点（地図の空き地点を指したならそこ）に新しく作り、名前はその場所に付く。名前が無ければ、検出の立ち寄りと同じく
   *   後で自動で名前を引けるように解決の記録を付けない。
   *
   * この立ち寄り中のために場所を新しく作ったかは、確保の結果で集約に渡す（選び直す・やめるときに片付ける）。
   */
  suspend fun start(
    trackId: Uuid,
    anchorLatitude: Double,
    anchorLongitude: Double,
    arrivalTime: Date,
    place: StopPlaceChoice,
  ) {
    // 記録中の操作なので、施設を API で確かめるのを待たずに始める（待つ間に記録を終える・選び直すと、後から上書きしてしまう）。
    // アイコンで選んだ施設は後で確かめ、登録済みの場所と同じ施設ならそこへまとめる（→ adr/0083）。
    val facility = (place as? StopPlaceChoice.Facility)?.facility?.withoutLookup()
    unitOfWork.run {
      val recording = load(recordings, TrackId(trackId)) ?: return@run
      val allocated = when (place) {
        // 今の立ち寄り中の場所のまま（選び直しの既定）なら、何も変えない。検出の立ち寄り中のために作った場所を
        // 自分で選んだ印（USER）にすると、やめたときに片付かなくなるため。
        is StopPlaceChoice.Existing -> if (PlaceId(place.placeId) == recording.currentStay?.placeId) {
          AllocatedPlace(PlaceId(place.placeId), created = false)
        } else {
          allocation.forExisting(this, PlaceId(place.placeId))
        }

        is StopPlaceChoice.Facility -> allocation.forUser(
          this,
          anchor = Coordinate(place.latitude, place.longitude),
          facility = facility,
          name = null,
          newPlace = false,
          markResolved = true,
        )

        is StopPlaceChoice.New -> {
          val placeName = PlaceName.of(place.name)
          allocation.forUser(
            this,
            anchor = place.at ?: Coordinate(anchorLatitude, anchorLongitude),
            facility = null,
            name = placeName,
            newPlace = true,
            markResolved = place.decidedByUser,
          )
        }
      }
      recording.startStay(allocated.placeId, allocated.created, Coordinate(anchorLatitude, anchorLongitude), arrivalTime.toInstant())
      save(recordings, recording)
      logger.i("Started live stop (place ${allocated.placeId.value}) for track $trackId")
    }
  }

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
