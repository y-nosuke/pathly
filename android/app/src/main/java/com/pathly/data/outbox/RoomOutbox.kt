package com.pathly.data.outbox

import com.pathly.data.local.dao.OutboxDao
import com.pathly.data.local.entity.OutboxEventEntity
import com.pathly.domain.place.PlaceResolutionRequest
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.place.ResolvePlaceRegion
import com.pathly.domain.shared.DeferredEvent
import com.pathly.domain.shared.Outbox
import java.time.Clock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/** [Outbox] の実装。イベントを `outbox_events` の行にし（→ [OutboxEventEntity]）、処理の予約は [OutboxScheduler]（本番は `OutboxWorker`）。 */
@Singleton
class RoomOutbox @Inject constructor(
  private val dao: OutboxDao,
  private val clock: Clock,
  private val scheduler: OutboxScheduler,
) : Outbox {

  override suspend fun add(events: Collection<DeferredEvent>) {
    val now = Date.from(clock.instant())
    for (event in events) {
      val (type, placeId) = event.toRow()
      dao.add(type, placeId, now)
    }
  }

  override suspend fun complete(events: Collection<DeferredEvent>) {
    for (event in events) {
      val (type, placeId) = event.toRow()
      dao.remove(type, placeId)
    }
  }

  override fun schedule() = scheduler.schedule()

  /** 起動時の突き合わせ: イベントを通らずに「まだ引いていない」状態になった場所の仕事を積み、残っていれば予約する（→ [OutboxDao.seedNames]）。 */
  suspend fun reconcile() {
    val now = Date.from(clock.instant())
    dao.seedNames(now)
    dao.seedRegions(now)
    if (dao.count() > 0) schedule()
  }

  private fun DeferredEvent.toRow(): Pair<String, Uuid> = when (this as PlaceResolutionRequest) {
    is ResolvePlaceName -> OutboxEventEntity.TYPE_RESOLVE_PLACE_NAME to placeId.value
    is ResolvePlaceRegion -> OutboxEventEntity.TYPE_RESOLVE_PLACE_REGION to placeId.value
  }
}
