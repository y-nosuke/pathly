package com.pathly.domain.shared

// 集約の id（→ docs/designs/domain-model.md の「値オブジェクト」）。
// 種類ごとに別の型にして、場所の id と立ち寄りの id を取り違えたらコンパイルで落ちるようにする。
// Room の Entity・DAO は素の Long のまま持ち、変換は data の境界で行う（`PlaceId(entity.id)`・`id.value`）。

/** 場所の id（`places.id`）。 */
@JvmInline
value class PlaceId(val value: Long)

/** 立ち寄りの id（`stops.id`）。 */
@JvmInline
value class StopId(val value: Long)

/** 経路の id（`gps_tracks.id`）。 */
@JvmInline
value class TrackId(val value: Long)

/** 計画の id（`plans.id`）。 */
@JvmInline
value class PlanId(val value: Long)

/** 計画の下書きの id（`plan_drafts.id`）。 */
@JvmInline
value class PlanDraftId(val value: Long)
