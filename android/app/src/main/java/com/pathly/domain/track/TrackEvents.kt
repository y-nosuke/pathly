package com.pathly.domain.track

import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StopId
import com.pathly.domain.shared.TrackId

// 経路の集約（[Track]）が出すイベント（→ docs/designs/domain-model.md の「経路」）。立ち寄りの変化は [StopsChanged]。

/** 名前・お気に入りを変えた。受けるポリシーはまだ無い。 */
data class TrackEdited(val trackId: TrackId) : DomainEvent

/** 補正の点を作り直した（→ [Track.resmooth]）。受けるのは補正の点の投影（`SmoothedPointsProjection`）で、[points] に差し替える。 */
data class TrackResmoothed(val trackId: TrackId, val points: List<GpsPoint>) : DomainEvent

/** 記録を終えた（→ adr/0021）。受けるポリシーは無い。 */
data class TrackFinalized(val trackId: TrackId) : DomainEvent

/** 立ち寄りをまとめた。[absorbedIds] の立ち寄りは消え、[survivorId] に吸い込まれた。 */
data class StopsMerged(val survivorId: StopId, val absorbedIds: Set<StopId>) : DomainEvent

/** 経路に写真を足した。受けるのは原本の同期を積むポリシー。 */
data class PhotosAdded(val trackId: TrackId, val photos: List<Photo>) : DomainEvent

/** 経路から写真を外した（経路を消して一緒に消える写真を含む）。受けるのは原本の同期を積むポリシー。 */
data class PhotosRemoved(val trackId: TrackId, val contentHashes: Set<String>) : DomainEvent

/**
 * 経路を消した（立ち寄りも一緒に消える）。行を消すのはポリシーを回し終えた後なので、ポリシーが読む DB にはまだ立ち寄りが残っている。
 * 受け手は [stopIds] を事実から外して判断する。
 *
 * @property placeIds 消える立ち寄りが指していた場所（その場所の行きたいが戻りうる → adr/0065）。
 * @property stopIds 消える立ち寄り。
 */
data class TrackDeleted(val trackId: TrackId, val placeIds: Set<PlaceId>, val stopIds: Set<StopId>) : DomainEvent
