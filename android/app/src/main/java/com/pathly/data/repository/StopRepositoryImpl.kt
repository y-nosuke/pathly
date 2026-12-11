package com.pathly.data.repository

import com.pathly.data.local.dao.SmoothedPointDao
import com.pathly.data.local.dao.StopDao
import com.pathly.data.local.entity.StopEntity
import com.pathly.data.places.PlacesNameResolver
import com.pathly.domain.model.DetectedStop
import com.pathly.domain.model.Geo
import com.pathly.domain.model.Stop
import com.pathly.domain.model.StopCandidate
import com.pathly.domain.model.StopDetector
import com.pathly.domain.repository.StopRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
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
  private val session: PlaceStopSession,
) : StopRepository {

  private val mutex get() = session.mutex

  override fun getStopsForTrack(trackId: Long): Flow<List<Stop>> = stopDao.getStopsWithPlaceByTrack(trackId).map { list -> list.map { it.toStop() } }

  override suspend fun detectMissingStops(trackId: Long): List<StopCandidate> = mutex.withLock {
    val smoothed = smoothedPointDao.getByTrack(trackId).map { it.toGpsPoint() }
    // 記録中（この端末プロセスでライブ検出が動作中＝境界エントリがある）は、ライブ検出が
    // 受け持つ末尾（境界より後）を候補から外し、確定済みの「過去」だけを対象にする。これで
    // 「滞在中の立ち寄り」や、あとでライブ検出が確定保存する区間との二重登録を防ぐ。境界（＝最後に
    // 確定した立ち寄りの departure）以前なら、記録中に誤って消した立ち寄りも候補に出せる。
    // 終了済みの経路は境界エントリが無いので全点が対象（従来どおり）。
    val boundaryMillis = session.detectionHighWaterMillis[trackId]
    val detected = StopDetector.detect(smoothed).let { list ->
      if (boundaryMillis != null) list.filter { it.departureTime.time <= boundaryMillis } else list
    }
    val existing = stopDao.getByTrack(trackId)
    // 既存の立ち寄りと時間帯が重なる候補は「一覧に有る」とみなして除外する（非破壊・追加提案）。
    val missing = detected.filter { candidate -> existing.none { timeOverlaps(candidate, it) } }
    // 追加前の判断用に表示名を用意する（永続化はしない）。
    missing.map { resolveCandidate(it) }
  }

  /**
   * 候補に表示名を添える。近く（30m）に命名済み place があれば無料で再利用し、無ければ
   * オンライン時のみ Places で1回引く。オフライン／POI無しは名前 null。永続化はしない。
   */
  private suspend fun resolveCandidate(d: DetectedStop): StopCandidate {
    // 近く（30m）に「名前のある」place（自分の名前 or Google 名）があれば無料で再利用する。
    // 近傍だけを Google 情報つきの1クエリで取る（以前は全件を読み、place ごとに
    // google_places を引き直す N+1 になっていた）。
    for (place in places.namedPlacesNear(d.latitude, d.longitude)) {
      if (Geo.distanceMeters(place.latitude, place.longitude, d.latitude, d.longitude) > PlaceOperations.DEDUPE_RADIUS_METERS) continue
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
    return when (val outcome = placesNameResolver.resolve(d.latitude, d.longitude)) {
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
  }

  /** 検出候補と既存の立ち寄りの滞在時間帯が重なるか（重なれば同じ訪問とみなす）。 */
  private fun timeOverlaps(candidate: DetectedStop, existing: StopEntity): Boolean = candidate.arrivalTime.before(existing.departureTime) && existing.arrivalTime.before(candidate.departureTime)
}
