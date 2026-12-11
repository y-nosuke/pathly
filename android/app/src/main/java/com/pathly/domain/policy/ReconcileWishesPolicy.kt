package com.pathly.domain.policy

import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.PlaceStops
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.domain.track.StopsChanged
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 立ち寄りが変わったら、変わった場所の行きたいを立ち寄りの事実に合わせる（→ adr/0036・0065・docs/designs/domain-model.md の「ポリシー」）。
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

  override fun handles(event: DomainEvent): Boolean = event is StopsChanged

  override suspend fun on(event: DomainEvent, scope: UnitOfWorkScope) {
    reconcile((event as StopsChanged).placeIds, scope)
  }

  /**
   * [placeIds] の場所の行きたいを、立ち寄りの事実に合わせる。
   *
   * `StopsChanged` を出す経路の集約ができるまで（#365）は、今の呼び出し口（`reconcileWishes()`・経路を消す）がここを直接呼ぶ。
   * そこではどの場所が変わったか分からないので、[reconcileAll] で行きたいの見直しで変わりうる場所を全部見る。
   *
   * @return 変わった場所の数。
   */
  suspend fun reconcile(placeIds: Collection<PlaceId>, scope: UnitOfWorkScope): Int {
    if (placeIds.isEmpty()) return 0
    val loaded = scope.loadAll(places, placeIds)
    val facts = stops.stopsOf(loaded.map { it.id })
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

  /** 行きたいの見直しで変わりうる場所（いま行きたい・立ち寄りで終わった履歴がある）を全部見直す。#365 で消える。 */
  suspend fun reconcileAll(scope: UnitOfWorkScope): Int = reconcile(stops.placesToReconcileWishes(), scope)

  private companion object {
    val logger = Logger("ReconcileWishesPolicy")
  }
}
