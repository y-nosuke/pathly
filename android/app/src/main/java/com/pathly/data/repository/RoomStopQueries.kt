package com.pathly.data.repository

import com.pathly.data.local.dao.StopDao
import com.pathly.domain.query.StopQueries
import com.pathly.domain.query.StopView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [StopQueries] の実装（Room）。立ち寄りは書かない（書くのは経路の集約の Repository → [RoomTrackRepository]）。 */
@Singleton
class RoomStopQueries @Inject constructor(
  private val stopDao: StopDao,
) : StopQueries {

  override fun observeStopsOfTrack(trackId: Uuid): Flow<List<StopView>> = stopDao.getStopsWithPlaceByTrack(trackId).map { list -> list.map { it.toStop() } }
}
