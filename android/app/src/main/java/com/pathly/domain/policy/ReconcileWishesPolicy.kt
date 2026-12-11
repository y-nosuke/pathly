package com.pathly.domain.policy

import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.StopsChanged
import com.pathly.domain.track.TrackDeleted
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄りが変わった（[StopsChanged]）・経路を消した（[TrackDeleted]）ら、変わった場所の行きたいを立ち寄りの事実に合わせる
 * （→ adr/0036・0065・docs/designs/domain-model.md の「ポリシー」）。
 *
 * 判断は場所の集約（[com.pathly.domain.place.Place.reconcileWithStops]）が持ち、ここは場所と立ち寄りの事実を読んで渡すだけ。
 * 変わった場所だけ保存する。場所はまとめて読む（問い合わせの回数を場所の数に比例させない）。
 */
@Singleton
class ReconcileWishesPolicy @Inject constructor(
  private val places: PlaceRepository,
  private val stops: PlaceStopsQueries,
  private val clock: Clock,
) : Policy {

  override fun handles(event: DomainEvent): Boolean = event is StopsChanged || event is TrackDeleted

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    when (event) {
      is StopsChanged -> reconcile(event.placeIds, scope)

      // 経路の行を消すのはポリシーの後なので、DB にはまだ消える立ち寄りが残っている。事実から外して判断する。
      is TrackDeleted -> reconcile(event.placeIds, scope, excludingStops = event.stopIds)
    }
  }

  /**
   * [placeIds] の場所の行きたいを、立ち寄りの事実に合わせる。[excludingStops] は、もう無いものとして扱う立ち寄り。
   *
   * @return 変わった場所の数。
   */
  suspend fun reconcile(placeIds: Collection<PlaceId>, scope: UnitOfWorkScope, excludingStops: Set<StopId> = emptySet()): Int {
    if (placeIds.isEmpty()) return 0
    val loaded = scope.loadAll(places, placeIds)
    val facts = stops.stopsOf(loaded.map { it.id }).let { byPlace ->
      if (excludingStops.isEmpty()) byPlace else byPlace.mapValues { (_, f) -> PlaceStops(f.stops.filter { it.stopId !in excludingStops }) }
    }
    val now = clock.instant()
    var changed = 0
    for (place in loaded) {
      if (place.reconcileWithStops(facts[place.id] ?: PlaceStops.NONE, now)) {
        scope.save(places, place)
        changed++
      }
    }
    if (changed > 0) logger.i("Reconciled wishes with stops: $changed places changed")
    return changed
  }

  /**
   * 行きたいの見直しで変わりうる場所（いま行きたい・立ち寄りで終わった履歴がある）を全部見直す。どの場所の立ち寄りが変わったか
   * 分からない今の呼び出し口（場所をまとめる `PlaceRepositoryImpl.mergePlaces` とその取り消し）のためのつなぎ。#367 で消える。
   */
  suspend fun reconcileAll(scope: UnitOfWorkScope): Int = reconcile(stops.placesToReconcileWishes(), scope)

  private companion object {
    val logger = Logger("ReconcileWishesPolicy")
  }
}
