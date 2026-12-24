package com.pathly.data.local.entity

import java.util.Date
import kotlin.uuid.Uuid

/**
 * ある場所への訪問1件（stops × gps_tracks の JOIN 射影）。
 * 「場所→関連経路の一覧」に使う。詳細は docs/designs/wishlist.md を参照。
 */
data class PlaceVisitRow(
  val stopId: Uuid,
  val trackId: Uuid,
  val trackStartTime: Date,
  /** そのお出掛けの名前（付けていなければ null）。 */
  val trackName: String?,
  val arrivalTime: Date,
  val departureTime: Date,
  /** その訪問（stop）のメモ。null/空=メモ無し。 */
  val note: String?,
)
