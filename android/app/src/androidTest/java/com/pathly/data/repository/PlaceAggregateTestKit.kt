package com.pathly.data.repository

import com.pathly.data.local.PathlyDatabase
import com.pathly.data.local.RoomTransactionRunner
import com.pathly.domain.policy.Policy
import com.pathly.domain.policy.ReconcileWishesPolicy
import com.pathly.domain.shared.UnitOfWork
import java.time.Clock

/**
 * 本物の Room で場所・経路の集約の道（Unit of Work・集約の Repository・行きたいの見直しのポリシー）を組むためのテストの道具。
 * Hilt の組み立て（`di/UnitOfWorkModule`）と同じ組み合わせを手で作る。
 *
 * [session] は今の Repository（`PlaceOperations` など）と同じものを渡す（ロックを 1 つにするため）。
 */
class PlaceAggregateTestKit(
  database: PathlyDatabase,
  val session: PlaceStopSession = PlaceStopSession(),
  val clock: Clock = Clock.systemUTC(),
) {
  val places = RoomPlaceRepository(database.placeAggregateDao(), database.googlePlaceCategoryDao())
  val tracks = RoomTrackRepository(database.trackAggregateDao())
  val placeStops = RoomPlaceStopsQueries(database.placeAggregateDao())
  val reconcileWishesPolicy = ReconcileWishesPolicy(places, placeStops, clock)
  val unitOfWork = UnitOfWork(SessionWriteLock(session), RoomTransactionRunner(database), linkedSetOf<Policy>(reconcileWishesPolicy))
}
