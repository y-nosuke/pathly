package com.pathly.data.repository

import com.pathly.data.local.dao.TrackAggregateDao
import com.pathly.data.local.entity.GpsTrackEntity
import com.pathly.data.local.entity.StopEntity
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.Stop
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 経路の集約の Repository の実装（Room の `gps_tracks`・`stops` → docs/designs/domain-model.md の「経路」）。
 *
 * - 保存は丸ごとの姿を書くが、**Unit of Work が渡す DB の今の姿と比べて、変わった行だけ書く**（DB を読み直さない）。
 *   立ち寄りは id で突き合わせ、行の id を変えない（行きたいの履歴が立ち寄りの id で指すため）。
 * - Entity は今の列の型のまま。値オブジェクト・id の型との変換はここで行う。
 */
@Singleton
class RoomTrackRepository @Inject constructor(
  private val dao: TrackAggregateDao,
) : TrackRepository {

  override suspend fun load(id: TrackId, access: UnitOfWork.Access): Track? = loadAll(listOf(id), access).firstOrNull()

  override suspend fun loadAll(ids: Collection<TrackId>, access: UnitOfWork.Access): List<Track> {
    val trackIds = ids.map { it.value }.distinct()
    if (trackIds.isEmpty()) return emptyList()
    val tracks = dao.tracks(trackIds)
    if (tracks.isEmpty()) return emptyList()
    val stops = dao.stops(tracks.map { it.id }).groupBy { it.trackId }
    return tracks.map { it.toTrack(stops[it.id].orEmpty().sortedBy { s -> s.id }) }
  }

  override fun copyOf(aggregate: Track): Track = with(aggregate) {
    Track(
      id = id,
      startTime = startTime,
      endTime = endTime,
      recording = recording,
      name = name,
      favorite = favorite,
      totalDistanceMeters = totalDistanceMeters,
      stops = stops,
      createdAt = createdAt,
      updatedAt = updatedAt,
    )
  }

  override suspend fun save(aggregate: Track, stored: Track?, access: UnitOfWork.Access): TrackId {
    val trackId = when {
      // 新しい経路（記録を始めた）。
      aggregate.id == null -> dao.insertTrack(aggregate.toEntity(id = 0))

      // 取り消しで消した経路を戻す（元の id のまま）。
      stored == null -> dao.insertTrack(aggregate.toEntity(aggregate.id.value))

      else -> aggregate.id.value.also { id ->
        val entity = aggregate.toEntity(id)
        if (stored.toEntity(id) != entity) dao.updateTrack(entity)
      }
    }
    saveStops(trackId, aggregate.stops, stored?.stops.orEmpty())
    return TrackId(trackId)
  }

  override suspend fun delete(id: TrackId, access: UnitOfWork.Access) {
    dao.deleteTrack(id.value)
  }

  private suspend fun saveStops(trackId: Long, now: List<Stop>, stored: List<Stop>) {
    // DB の姿の行には必ず id がある。
    val storedById = stored.associateBy { checkNotNull(it.id) }
    val kept = now.mapNotNull { it.id }.toSet()
    val removed = storedById.keys.filter { it !in kept }
    if (removed.isNotEmpty()) dao.deleteStops(removed.map { it.value })
    val changed = now.filter { it.id != null && it.id in storedById && it != storedById[it.id] }
    if (changed.isNotEmpty()) dao.updateStops(changed.map { it.toEntity(trackId) })
    // 行の id が無い（足した立ち寄り）か、DB に無い id（取り消しで戻す立ち寄り）なら入れる。
    val added = now.filter { it.id == null || it.id !in storedById }
    if (added.isNotEmpty()) dao.insertStops(added.map { it.toEntity(trackId) })
  }

  private fun GpsTrackEntity.toTrack(stops: List<StopEntity>): Track = Track(
    id = TrackId(id),
    startTime = startTime.toInstant(),
    endTime = endTime?.toInstant(),
    recording = isActive,
    name = name,
    favorite = isFavorite,
    totalDistanceMeters = totalDistanceMeters,
    stops = stops.map { it.toStop() },
    createdAt = createdAt.toInstant(),
    updatedAt = updatedAt.toInstant(),
  )

  private fun StopEntity.toStop(): Stop = Stop(
    id = StopId(id),
    placeId = PlaceId(placeId),
    // 到着が出発より後の行は、今の書き込みでは作れないが、古い版や読み込んだデータにあっても経路ごと読めなくしない（出発を到着に揃えて読む）。
    period = StayPeriod.of(arrivalTime, if (departureTime.before(arrivalTime)) arrivalTime else departureTime),
    note = Note.of(note),
    createdAt = createdAt.toInstant(),
  )

  private fun Track.toEntity(id: Long): GpsTrackEntity = GpsTrackEntity(
    id = id,
    startTime = Date.from(startTime),
    endTime = endTime?.let(Date::from),
    isActive = recording,
    name = name,
    isFavorite = favorite,
    totalDistanceMeters = totalDistanceMeters,
    createdAt = Date.from(createdAt),
    updatedAt = Date.from(updatedAt),
  )

  private fun Stop.toEntity(trackId: Long): StopEntity = StopEntity(
    id = id?.value ?: 0,
    placeId = placeId.value,
    trackId = trackId,
    arrivalTime = period.arrivalAsDate(),
    departureTime = period.departureAsDate(),
    note = note?.value,
    createdAt = Date.from(createdAt),
  )
}
