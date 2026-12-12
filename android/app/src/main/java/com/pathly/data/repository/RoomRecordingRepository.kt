package com.pathly.data.repository

import com.pathly.data.local.dao.RecordingDao
import com.pathly.data.local.entity.RecordingEntity
import com.pathly.domain.recording.DetectedStay
import com.pathly.domain.recording.ManualStay
import com.pathly.domain.recording.Recording
import com.pathly.domain.recording.RecordingRepository
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録中の集約の Repository の実装（Room の `recordings` の 1 行 → adr/0072）。状態は全部この行にあり、メモリには持たない。
 * 保存は、Unit of Work が渡す DB の今の姿と比べて変わったときだけ書く（位置のバッチごとに呼ばれるため）。
 */
@Singleton
class RoomRecordingRepository @Inject constructor(private val dao: RecordingDao) : RecordingRepository {

  override suspend fun load(id: TrackId, access: UnitOfWork.Access): Recording? = dao.get(id.value)?.toRecording()

  override suspend fun loadAll(ids: Collection<TrackId>, access: UnitOfWork.Access): List<Recording> = if (ids.isEmpty()) {
    emptyList()
  } else {
    dao.getAll(ids.map { it.value }.distinct()).map { it.toRecording() }
  }

  override fun copyOf(aggregate: Recording): Recording = aggregate.copy()

  override suspend fun save(aggregate: Recording, stored: Recording?, access: UnitOfWork.Access): TrackId {
    if (stored == null || !stored.sameStateAs(aggregate)) dao.upsert(aggregate.toEntity())
    return aggregate.id
  }

  override suspend fun delete(id: TrackId, access: UnitOfWork.Access) {
    dao.delete(id.value)
  }
}

internal fun RecordingEntity.toRecording(): Recording = Recording(
  id = TrackId(trackId),
  detectionBoundary = detectionBoundary?.toInstant(),
  detectedStay = detectedArrival?.let { arrival ->
    DetectedStay(
      period = StayPeriod.of(arrival, detectedDeparture ?: arrival),
      center = Coordinate(checkNotNull(detectedLatitude), checkNotNull(detectedLongitude)),
      placeId = detectedPlaceId?.let(::PlaceId),
      visible = detectedVisible,
    )
  },
  manualStay = manualPlaceId?.let { placeId ->
    val arrival = checkNotNull(manualArrival).toInstant()
    ManualStay(
      placeId = PlaceId(placeId),
      arrival = arrival,
      anchor = Coordinate(checkNotNull(manualAnchorLatitude), checkNotNull(manualAnchorLongitude)),
      lastInside = manualLastInside?.toInstant() ?: arrival,
      createdPlace = manualCreatedPlace,
      outsideSince = manualOutsideSince?.toInstant(),
      note = Note.of(manualNote),
      dismissed = manualDismissed,
    )
  },
)

private fun Recording.toEntity(): RecordingEntity {
  val detected = detectedStay
  val manual = manualStay
  return RecordingEntity(
    trackId = id.value,
    detectionBoundary = detectionBoundary?.let(Date::from),
    detectedArrival = detected?.period?.arrivalAsDate(),
    detectedDeparture = detected?.period?.departureAsDate(),
    detectedLatitude = detected?.center?.latitude,
    detectedLongitude = detected?.center?.longitude,
    detectedPlaceId = detected?.placeId?.value,
    detectedVisible = detected?.visible ?: false,
    manualPlaceId = manual?.placeId?.value,
    manualArrival = manual?.arrival?.let(Date::from),
    manualAnchorLatitude = manual?.anchor?.latitude,
    manualAnchorLongitude = manual?.anchor?.longitude,
    manualLastInside = manual?.lastInside?.let(Date::from),
    manualCreatedPlace = manual?.createdPlace ?: false,
    manualOutsideSince = manual?.outsideSince?.let(Date::from),
    manualNote = manual?.note?.value,
    manualDismissed = manual?.dismissed ?: false,
  )
}
