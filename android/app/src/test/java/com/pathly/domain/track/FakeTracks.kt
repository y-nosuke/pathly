package com.pathly.domain.track

import com.pathly.domain.place.PlaceStops
import com.pathly.domain.place.StopFact
import com.pathly.domain.policy.Policy
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.shared.newUuid
import com.pathly.testing.uuid
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * テスト用の経路の集約の Repository（メモリ）。保存した姿を写しで持ち、読むたびに新しい写しを返す（DB と同じく、読んだ集約を直しても
 * 保存するまで変わらない）。id の無い経路・立ち寄りには、保存のときに id を振る。
 */
class FakeTrackRepository : TrackRepository {
  private val stored = linkedMapOf<TrackId, Track>()

  /** 保存した回数（何も書かない操作を確かめる）。 */
  var saveCount = 0
    private set

  /** 今の姿（テストの確かめ用）。 */
  operator fun get(id: Uuid): Track? = stored[TrackId(id)]?.copy()

  /** [trackId] の今の立ち寄り（到着順）。 */
  fun loadStopsOf(trackId: Uuid): List<Stop> = stored[TrackId(trackId)]?.stops.orEmpty().sortedBy { it.period.arrival }

  /** 全部の経路の立ち寄り。 */
  fun allStops(): List<Stop> = stored.values.flatMap { it.stops }

  /** [placeId] の場所の立ち寄りがある経路。 */
  fun loadTracksWithStopsAt(placeId: PlaceId): List<TrackId> = stored.values.filter { t -> t.stops.any { it.placeId == placeId } }.map { it.id }

  /** テストの前提として置く（id の無い立ち寄りには id を振る）。 */
  fun put(track: Track) {
    placedStops += track.stops.map { it.id }
    stored[track.id] = track.copy()
  }

  /** テストが前提として置いた立ち寄り（[createdStop] から除く）。 */
  private val placedStops = mutableSetOf<StopId>()

  /** 操作が新しく作った立ち寄りの id（id は作るときに振るので、テストからは前もって分からない）。 */
  fun createdStop(index: Int = 0): Uuid = allStops().map { it.id }.filter { it !in placedStops }[index].value

  override suspend fun load(id: TrackId, access: UnitOfWork.Access): Track? = stored[id]?.copy()

  override fun copyOf(aggregate: Track): Track = aggregate.copy()

  override suspend fun save(aggregate: Track, stored: Track?, access: UnitOfWork.Access) {
    saveCount++
    this.stored[aggregate.id] = aggregate.copy()
  }

  override suspend fun delete(id: TrackId, access: UnitOfWork.Access) {
    stored.remove(id)
  }

  private fun Track.copy(): Track = Track(
    id = id,
    startTime = startTime,
    endTime = endTime,
    recording = recording,
    name = name,
    favorite = favorite,
    totalDistanceMeters = totalDistanceMeters,
    stops = stops,
    photos = photos,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )
}

/** [FakeTrackRepository] の立ち寄りから、場所の集約が判断に使う事実を読む（本物と同じく、今保存されている立ち寄りを見る）。 */
class TrackBackedPlaceStopsQueries(private val tracks: FakeTrackRepository) : PlaceStopsQueries {
  override suspend fun loadStopsOf(placeIds: Collection<PlaceId>): Map<PlaceId, PlaceStops> {
    val all = tracks.allStops()
    return placeIds.associateWith { pid ->
      PlaceStops(all.filter { it.placeId == pid }.map { StopFact(it.id, it.period.arrival) })
    }
  }

  override suspend fun loadTracksWithStopsAt(placeId: PlaceId): List<TrackId> = tracks.loadTracksWithStopsAt(placeId)
}

/** 受けたイベントを覚えるだけのポリシー（どの操作がどのイベントを出したかを確かめる）。 */
class RecordingPolicy : Policy {
  val events = mutableListOf<DomainEvent>()

  override fun handles(event: DomainEvent): Boolean = true

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    events += event
  }
}

val T0: Instant = Instant.parse("2026-05-01T00:00:00Z")

/** [T0] から [minutes] 分後。 */
fun at(minutes: Long): Instant = T0.plusSeconds(minutes * 60)

/** テスト用の立ち寄り（[arrivalMin]〜[departureMin] は [T0] からの分）。 */
fun testStop(
  id: Uuid?,
  placeId: Uuid,
  arrivalMin: Long,
  departureMin: Long = arrivalMin + 10,
  note: String? = null,
): Stop = Stop(
  // id が null なら振る（作ったときに振る → adr/0077）。
  id = StopId(id ?: newUuid()),
  placeId = PlaceId(placeId),
  period = StayPeriod(at(arrivalMin), at(departureMin)),
  note = Note.of(note),
  createdAt = T0,
)

/** テスト用の経路（終えた経路。立ち寄りは引数で）。 */
fun testTrack(
  id: Uuid = uuid(1),
  stops: List<Stop> = emptyList(),
  name: String? = null,
  recording: Boolean = false,
  totalDistanceMeters: Double? = null,
  photos: List<Photo> = emptyList(),
): Track = Track(
  id = TrackId(id),
  startTime = T0,
  endTime = if (recording) null else at(600),
  recording = recording,
  name = name,
  favorite = false,
  totalDistanceMeters = totalDistanceMeters,
  stops = stops,
  photos = photos,
  createdAt = T0,
  updatedAt = T0,
)
