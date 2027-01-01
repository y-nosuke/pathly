package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.query.PlaceQueries
import com.pathly.domain.recording.DetectedStop
import com.pathly.domain.recording.RecordedPoints
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.recording.StopDetector
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.TrackRepository
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 経路詳細の再解析（→ docs/specs/stops.md）: 経路を検出し直し、既存の立ち寄りと**時間帯が重ならない**「一覧に無い」候補を返す。
 * **何も書かない**（候補から選んで足すのは `AddManualStopUseCase`）。到着時刻の順。
 *
 * 候補には追加前の判断用の表示名を添える。近くの名前のある場所から借りる（無料）か、無ければ Places で 1 回引く
 * （オフラインなどは名前 null）。
 *
 * DB を読んで候補を出し、名前を借りるところまでは Unit of Work の中で行う（同じ時点の姿で比べるため。書かないので何もコミットしない）。
 * **Places で名前を引くのは Unit of Work を抜けた後**（ロックを持ったまま通信すると、記録中の書き込みまで止まる → adr/0067）。
 */
@Singleton
class DetectMissingStopsUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val recordings: RecordingRepository,
  private val points: RecordedPoints,
  private val placeQueries: PlaceQueries,
  private val nameLookup: PlaceNameLookup,
) {

  suspend operator fun invoke(trackId: Uuid): List<StopCandidate> {
    val id = TrackId(trackId)
    val candidates = unitOfWork.run {
      val track = load(tracks, id) ?: return@run emptyList()
      // 記録中（記録中の集約がある。中断した経路も）は、記録中の検出が受け持つ末尾（到達点より後）を候補から外し、
      // 確定済みの「過去」だけを対象にする。これで「立ち寄り中」や、あとで記録中の検出が確定保存する区間との二重登録を防ぐ。
      // 到達点（＝最後に確定した立ち寄りの出発）以前なら、記録中に誤って消した立ち寄りも候補に出せる。
      // 到達点がまだ無ければ、記録中は何も候補にしない。終えた経路は記録中の集約が無いので全点が対象。
      val boundaryMillis = load(recordings, id)?.let { it.detectionBoundary?.toEpochMilli() ?: Long.MIN_VALUE }
      val detected = StopDetector.detect(points.smoothedAfter(id, after = null)).let { list ->
        if (boundaryMillis != null) list.filter { it.departureTime.time <= boundaryMillis } else list
      }
      // 既存の立ち寄りと時間帯が重なる候補は「一覧に有る」とみなして除外する。
      val missing = detected.filter { candidate -> track.stops.none { overlaps(candidate, it.period) } }
      missing.map { it to reusedName(it) }
    }
    return candidates.map { (detected, reused) -> reused ?: lookUpName(detected) }
  }

  /** 近く（同じ場所とみなす距離）に「名前のある」場所（自分の名前か Google の名前）があれば、その名前を借りた候補（無ければ null）。 */
  private suspend fun reusedName(d: DetectedStop): StopCandidate? {
    val nearestFirst = placeQueries.loadNamedPlacesNear(d.latitude, d.longitude)
      .map { it to Geo.distanceMeters(it.latitude, it.longitude, d.latitude, d.longitude) }
      .filter { (_, distance) -> distance <= PlaceAllocation.SAME_PLACE_RADIUS_METERS }
      .sortedBy { (_, distance) -> distance }
    for ((place, _) in nearestFirst) {
      val name = place.name ?: place.googleName ?: continue
      return StopCandidate(d, name, place.googleAddress, place.category, place.googlePlaceId, place.googleLatitude, place.googleLongitude, namedAfter = place.placeId)
    }
    return null
  }

  /** Places で 1 回引いて名前を添える。オフライン・施設なしは名前 null。**Unit of Work の外で呼ぶ**。 */
  private suspend fun lookUpName(d: DetectedStop): StopCandidate = when (val result = nameLookup.lookup(Coordinate(d.latitude, d.longitude))) {
    is PlaceNameLookup.Result.Found -> with(result.facility) {
      StopCandidate(d, name, address, category, googlePlaceId, coordinate?.latitude, coordinate?.longitude)
    }

    PlaceNameLookup.Result.NoMatch, PlaceNameLookup.Result.NotAttempted -> StopCandidate(d)
  }

  /** 検出した候補と既存の立ち寄りの滞在の時間帯が重なるか（重なれば同じ訪問とみなす）。 */
  private fun overlaps(candidate: DetectedStop, existing: StayPeriod): Boolean = candidate.overlaps(existing.arrival, existing.departure)
}

/** 立ち寄りの時間帯 [arrival]〜[departure] と重なるか（重なる候補は「一覧に有る」とみなす）。 */
internal fun DetectedStop.overlaps(arrival: Instant, departure: Instant): Boolean = arrivalTime.time < departure.toEpochMilli() && arrival.toEpochMilli() < departureTime.time
