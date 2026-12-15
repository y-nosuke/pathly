package com.pathly.data.repository

import com.pathly.data.local.dao.RecordingDao
import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.DetectedStop
import com.pathly.domain.model.Geo
import com.pathly.domain.model.Stop
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.model.StopDetector
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.repository.StopRepository
import com.pathly.domain.shared.WriteLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄りの読み出し（経路ごとの一覧・再解析の候補）。立ち寄りを書くのは経路の集約（`com.pathly.domain.track.Track`）と
 * そのアプリケーションサービス（`StopEditUseCase`・`AddManualStopUseCase`）で、ここは書かない。
 */
@Singleton
class StopRepositoryImpl @Inject constructor(
  private val stopDao: StopDao,
  private val smoothedPointDao: SmoothedPointDao,
  private val placesNameResolver: PlacesNameResolver,
  private val places: PlaceOperations,
  private val writeLock: WriteLock,
  private val recordingDao: RecordingDao,
) : StopRepository {

  override fun getStopsForTrack(trackId: Long): Flow<List<Stop>> = stopDao.getStopsWithPlaceByTrack(trackId).map { list -> list.map { it.toStop() } }

  /**
   * DB を読んで候補を出し、近くの命名済みの場所から名前を借りるところまでを書き込みのロックの中で行う（同じ時点の姿で比べるため）。
   * **Places で名前を引くのはロックを放した後**（ロックを持ったまま通信すると、記録中の書き込みまで止まる → adr/0067）。
   */
  override suspend fun detectMissingStops(trackId: Long): List<StopCandidate> {
    val candidates = writeLock.withLock {
      val smoothed = smoothedPointDao.getByTrack(trackId).map { it.toGpsPoint() }
      // 記録中（記録中の集約がある。中断した経路も）は、記録中の検出が受け持つ末尾（到達点より後）を候補から外し、
      // 確定済みの「過去」だけを対象にする。これで「立ち寄り中」や、あとで記録中の検出が確定保存する区間との二重登録を防ぐ。
      // 到達点（＝最後に確定した立ち寄りの出発）以前なら、記録中に誤って消した立ち寄りも候補に出せる。
      // 到達点がまだ無ければ、記録中は何も候補にしない。終えた経路は記録中の集約が無いので全点が対象。
      val boundaryMillis = recordingDao.get(trackId)?.let { it.detectionBoundary?.time ?: Long.MIN_VALUE }
      val detected = StopDetector.detect(smoothed).let { list ->
        if (boundaryMillis != null) list.filter { it.departureTime.time <= boundaryMillis } else list
      }
      val existing = stopDao.getByTrack(trackId)
      // 既存の立ち寄りと時間帯が重なる候補は「一覧に有る」とみなして除外する（非破壊・追加提案）。
      val missing = detected.filter { candidate -> existing.none { timeOverlaps(candidate, it) } }
      missing.map { it to reusedName(it) }
    }
    // 追加前の判断用に表示名を用意する（永続化はしない）。
    return candidates.map { (detected, reused) -> reused ?: lookUpName(detected) }
  }

  /**
   * 近く（30m）に「名前のある」place（自分の名前 or Google 名）があれば、その名前を無料で借りた候補を返す（無ければ null）。
   * 近傍だけを Google 情報つきの1クエリで取る（以前は全件を読み、place ごとに google_places を引き直す N+1 になっていた）。
   */
  private suspend fun reusedName(d: DetectedStop): StopCandidate? {
    for (place in places.namedPlacesNear(d.latitude, d.longitude)) {
      if (Geo.distanceMeters(place.latitude, place.longitude, d.latitude, d.longitude) > PlaceAllocation.SAME_PLACE_RADIUS_METERS) continue
      val name = place.name ?: place.googleName
      if (name != null) {
        return StopCandidate(
          d,
          name,
          place.googleAddress,
          place.category,
          place.googlePlaceId,
          place.googleLatitude,
          place.googleLongitude,
        )
      }
    }
    return null
  }

  /** オンライン時のみ Places で1回引いて名前を添える。オフライン／POI無しは名前 null。**ロックの外で呼ぶ**。 */
  private suspend fun lookUpName(d: DetectedStop): StopCandidate = when (val outcome = placesNameResolver.resolve(d.latitude, d.longitude)) {
    is PlacesNameResolver.Outcome.Found ->
      StopCandidate(
        d,
        outcome.name,
        outcome.address,
        outcome.category,
        outcome.googlePlaceId,
        outcome.latitude,
        outcome.longitude,
      )

    PlacesNameResolver.Outcome.NoMatch, PlacesNameResolver.Outcome.NotAttempted -> StopCandidate(d)
  }

  /** 検出候補と既存の立ち寄りの滞在時間帯が重なるか（重なれば同じ訪問とみなす）。 */
  private fun timeOverlaps(candidate: DetectedStop, existing: StopEntity): Boolean = candidate.arrivalTime.before(existing.departureTime) && existing.arrivalTime.before(candidate.departureTime)
}
