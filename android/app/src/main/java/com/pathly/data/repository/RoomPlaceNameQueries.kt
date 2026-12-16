package com.pathly.data.repository

import com.pathly.data.local.dao.PlaceDao
import com.pathly.domain.query.PlaceNameQueries
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import javax.inject.Inject
import javax.inject.Singleton

/** [PlaceNameQueries] の実装。対象の条件は経路詳細の「場所を取得」の件数（`PlaceDao.countPlacesWithoutGoogleIdForTrack`）と同じ。 */
@Singleton
class RoomPlaceNameQueries @Inject constructor(private val placeDao: PlaceDao) : PlaceNameQueries {

  override suspend fun loadPlacesWithoutFacility(trackId: TrackId): List<PlaceId> = placeDao.getPlacesWithoutGoogleIdForTrack(trackId.value).map { PlaceId(it.id) }
}
