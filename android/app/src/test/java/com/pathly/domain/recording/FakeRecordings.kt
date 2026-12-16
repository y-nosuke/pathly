package com.pathly.domain.recording

import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.time.Instant

/**
 * テスト用の記録中の集約の Repository（メモリ）。保存した姿を写しで持ち、読むたびに新しい写しを返す（読んだ集約を直しても保存するまで変わらない）。
 */
class FakeRecordingRepository : RecordingRepository {
  private val stored = linkedMapOf<TrackId, Recording>()

  /** 保存した回数（何も変えない操作が書かないことを確かめる）。 */
  var saveCount = 0
    private set

  /** 今の姿（テストの確かめ用）。 */
  operator fun get(id: Long): Recording? = stored[TrackId(id)]?.copy()

  /** 全部の記録中の集約。 */
  val all: List<Recording> get() = stored.values.map { it.copy() }

  /** テストの前提として置く。 */
  fun put(recording: Recording) {
    stored[recording.id] = recording.copy()
  }

  /** [trackId] の記録中の滞在が [placeId] の場所を使っている形で置く（場所を消す・まとめるテストの前提）。 */
  fun holding(trackId: Long, placeId: Long) {
    put(
      Recording(
        TrackId(trackId),
        detectionBoundary = null,
        detectedStay = null,
        manualStay = ManualStay(
          placeId = PlaceId(placeId),
          arrival = Instant.EPOCH,
          anchor = Coordinate(35.0, 139.0),
          lastInside = Instant.EPOCH,
          createdPlace = false,
          outsideSince = null,
          note = null,
          dismissed = false,
        ),
      ),
    )
  }

  override suspend fun load(id: TrackId, access: UnitOfWork.Access): Recording? = stored[id]?.copy()

  override suspend fun loadAll(ids: Collection<TrackId>, access: UnitOfWork.Access): List<Recording> = ids.mapNotNull { stored[it]?.copy() }

  override fun copyOf(aggregate: Recording): Recording = aggregate.copy()

  override suspend fun save(aggregate: Recording, stored: Recording?, access: UnitOfWork.Access): TrackId {
    saveCount++
    this.stored[aggregate.id] = aggregate.copy()
    return aggregate.id
  }

  override suspend fun delete(id: TrackId, access: UnitOfWork.Access) {
    stored.remove(id)
  }
}

/** [FakeRecordingRepository] の今の姿から読む記録中のクエリ（本物と同じく、保存されている状態を見る）。 */
class FakeRecordingQueries(private val recordings: FakeRecordingRepository) : RecordingQueries {
  override fun observeCurrentStop(): Flow<StopView?> = emptyFlow()

  override suspend fun loadRecordingTrackId(): TrackId? = recordings.all.firstOrNull()?.id

  override suspend fun loadHeldPlaces(placeIds: Collection<PlaceId>): Set<PlaceId> = recordings.all.flatMap { it.heldPlaces }.filter { it in placeIds }.toSet()

  override suspend fun loadRecordingsHolding(placeId: PlaceId): Set<TrackId> = recordings.all.filter { placeId in it.heldPlaces }.map { it.id }.toSet()
}

/** テスト用の記録の点の列（メモリ）。 */
class FakeRecordedPoints : RecordedPoints {
  val rawPoints = mutableMapOf<TrackId, MutableList<GpsPoint>>()
  val smoothedPoints = mutableMapOf<TrackId, MutableList<GpsPoint>>()

  /** [appendSmoothed] に渡った通し番号の始まり（差分だけを書くことを確かめる）。 */
  val appendedFrom = mutableListOf<Int>()

  override suspend fun appendRaw(trackId: TrackId, points: List<GpsPoint>) {
    rawPoints.getOrPut(trackId) { mutableListOf() } += points
  }

  override suspend fun raw(trackId: TrackId): List<GpsPoint> = rawPoints[trackId].orEmpty().sortedBy { it.timestamp }

  override suspend fun smoothedCount(trackId: TrackId): Int = smoothedPoints[trackId]?.size ?: 0

  override suspend fun smoothedAfter(trackId: TrackId, after: Instant?): List<GpsPoint> = smoothedPoints[trackId].orEmpty().filter { after == null || it.timestamp.toInstant().isAfter(after) }

  override suspend fun appendSmoothed(trackId: TrackId, firstSeq: Int, points: List<GpsPoint>) {
    val list = smoothedPoints.getOrPut(trackId) { mutableListOf() }
    check(list.size == firstSeq) { "補正の点の通し番号が飛んだ（${list.size} の次に $firstSeq）" }
    appendedFrom += firstSeq
    list += points
  }

  override suspend fun replaceSmoothed(trackId: TrackId, points: List<GpsPoint>) {
    smoothedPoints[trackId] = points.toMutableList()
  }
}

/** [StayPeriod] を [Instant] の秒で作る（テストの読みやすさのため）。 */
fun periodOfSeconds(arrivalSec: Long, departureSec: Long): StayPeriod = StayPeriod(Instant.ofEpochSecond(arrivalSec), Instant.ofEpochSecond(departureSec))
