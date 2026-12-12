package com.pathly.domain.usecase

import com.pathly.domain.recording.Recording
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.util.Logger
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録中の「立ち寄り中」を、記録画面・経路の詳細から手で直す（→ docs/specs/stops.md の「今ここを立ち寄り」・docs/specs/recording.md）。
 * 決まりは記録中の集約（[Recording]）にある。どれも記録中でなければ何もしない。立ち寄り中の表示は `RecordingQueries` から流れる。
 */
@Singleton
class LiveStopUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val recordings: RecordingRepository,
  private val stopPlaces: StopPlaces,
) {

  private val logger = Logger("LiveStopUseCase")

  /**
   * 「今ここを立ち寄り」: その場で立ち寄り中を始める（3 分待たない）。到着は [arrivalTime]。押した地点（[anchorLatitude]・[anchorLongitude]）から
   * 検出と同じ半径の外に出たら確定する。場所は手で足す立ち寄りと同じ決め方（[StopPlaces.placeForLiveStop]）。
   * すでに立ち寄り中なら、到着はそのままに場所だけ選び直す。
   */
  suspend fun start(
    trackId: Long,
    anchorLatitude: Double,
    anchorLongitude: Double,
    arrivalTime: Date,
    latitude: Double,
    longitude: Double,
    name: String?,
    googlePlaceId: String?,
    googleName: String?,
  ) {
    unitOfWork.run {
      val recording = load(recordings, TrackId(trackId)) ?: return@run
      val place = stopPlaces.placeForLiveStop(latitude, longitude, name, googlePlaceId, googleName)
      recording.startStay(place.placeId, place.created, Coordinate(anchorLatitude, anchorLongitude), arrivalTime.toInstant())
      save(recordings, recording)
      logger.i("Started live stop (place ${place.placeId.value}) for track $trackId")
    }
  }

  /** 立ち寄り中のメモを付ける・直す（空なら消す）。確定した立ち寄りに入る。 */
  suspend fun editNote(trackId: Long, note: String?) = edit(trackId) { it.editStayNote(Note.of(note)) }

  /** 立ち寄り中の到着時刻を直す（滞在の始まり）。出発は離れたときに決まるので直さない。 */
  suspend fun editArrival(trackId: Long, arrivalTime: Date) = edit(trackId) { it.editStayArrival(arrivalTime.toInstant()) }

  /** 立ち寄り中をやめる（誤検知の取り消し）。その場を離れるまで同じ滞在を立ち寄りにしない。 */
  suspend fun dismiss(trackId: Long) {
    edit(trackId) { it.dismissStay() }
    logger.i("Dismissed live stop for track $trackId")
  }

  private suspend fun edit(trackId: Long, change: (Recording) -> Unit) {
    unitOfWork.run {
      val recording = load(recordings, TrackId(trackId)) ?: return@run
      change(recording)
      save(recordings, recording)
    }
  }
}
