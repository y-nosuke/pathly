package com.pathly.domain.shared

import kotlin.uuid.Uuid

// 集約の id（→ docs/designs/domain-model.md の「値オブジェクト」・adr/0077）。
// 種類ごとに別の型にして、場所の id と立ち寄りの id を取り違えたらコンパイルで落ちるようにする。
// 中身は UUIDv7。作ったときにアプリが振る（`PlaceId.new()`）。DB には TEXT で入れる（Room の型変換 `Converters`）。
// Room の Entity・DAO は素の Uuid のまま持ち、変換は data の境界で行う（`PlaceId(entity.id)`・`id.value`）。
// id の順番に意味を持たせない（並べるときは日時の列で並べ、id は同じ値どうしの順を決めるだけに使う）。

/** 新しい id を振る（UUIDv7）。集約の id は各 `〜Id.new()`、集約でない行（行きたい場所・計画の版など）は Entity の既定値で使う。 */
fun newUuid(): Uuid = Uuid.generateV7()

/** 場所の id（`places.id`）。 */
@JvmInline
value class PlaceId(val value: Uuid) {
  companion object {
    fun new(): PlaceId = PlaceId(newUuid())
  }
}

/** 立ち寄りの id（`stops.id`）。 */
@JvmInline
value class StopId(val value: Uuid) {
  companion object {
    fun new(): StopId = StopId(newUuid())
  }
}

/** 経路の id（`gps_tracks.id`）。 */
@JvmInline
value class TrackId(val value: Uuid) {
  companion object {
    fun new(): TrackId = TrackId(newUuid())
  }
}

/** 計画の id（`plans.id`）。 */
@JvmInline
value class PlanId(val value: Uuid) {
  companion object {
    fun new(): PlanId = PlanId(newUuid())
  }
}

/** 計画の下書きの id（`plan_drafts.id`）。 */
@JvmInline
value class PlanDraftId(val value: Uuid) {
  companion object {
    fun new(): PlanDraftId = PlanDraftId(newUuid())
  }
}
