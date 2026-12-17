package com.pathly.data.repository

import com.pathly.data.local.dao.RecordingDao
import com.pathly.domain.query.RecordingQueries
import com.pathly.domain.query.StopView
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [RecordingQueries] の実装（Room の `recordings` と場所の表）。 */
@Singleton
class RoomRecordingQueries @Inject constructor(
  private val dao: RecordingDao,
  private val places: PlaceOperations,
) : RecordingQueries {

  @OptIn(ExperimentalCoroutinesApi::class)
  override fun observeCurrentStop(): Flow<StopView?> = dao.observeWithPlaces()
    .mapLatest { rows ->
      // 新しい経路を先に見る（中断したまま残った古い経路より、今記録している経路を出す）。
      rows.asReversed().firstNotNullOfOrNull { row ->
        val stay = row.toRecording().currentStay ?: return@firstNotNullOfOrNull null
        val place = places.placeOf(stay.placeId.value) ?: return@firstNotNullOfOrNull null
        StopView(
          id = Uuid.NIL,
          place = place,
          trackId = row.trackId,
          arrivalTime = stay.period.arrivalAsDate(),
          departureTime = stay.period.departureAsDate(),
          note = stay.note?.value,
        )
      }
    }
    .distinctUntilChanged()

  override suspend fun loadRecordingTrackId(): TrackId? = dao.trackIds().lastOrNull()?.let(::TrackId)

  override suspend fun loadHeldPlaces(placeIds: Collection<PlaceId>): Set<PlaceId> = if (placeIds.isEmpty()) {
    emptySet()
  } else {
    dao.heldPlaceIds(placeIds.map { it.value }.distinct()).mapTo(HashSet(), ::PlaceId)
  }

  override suspend fun loadRecordingsHolding(placeId: PlaceId): Set<TrackId> = dao.trackIdsHolding(placeId.value).mapTo(HashSet(), ::TrackId)
}
