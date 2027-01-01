package com.pathly.domain.recording

import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.DomainEvent
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.Note
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.StayPeriod
import com.pathly.domain.shared.TrackId
import java.time.Instant

// 記録中の集約（[Recording]）が出すイベント（→ docs/designs/domain-model.md の「記録」「ポリシー」）。

/**
 * 補正の点が確定した（投影のポリシーが `smoothed_points` に書き足す）。
 *
 * @property firstSeq [points] の最初の点の通し番号（保存済みの補正の点の数）。
 */
data class PointsRecorded(val trackId: TrackId, val firstSeq: Int, val points: List<GpsPoint>) : DomainEvent

/** 記録を終え、経路全体を平滑化した（投影のポリシーが `smoothed_points` を [points] に差し替える）。 */
data class PointsSmoothed(val trackId: TrackId, val points: List<GpsPoint>) : DomainEvent

/** 検出の立ち寄り中を初めて見せる（ポリシーが場所を確保し、[Recording.assignStayPlace] で返す。1 つの滞在に 1 回 → adr/0023）。 */
data class StopStarted(val trackId: TrackId, val arrival: Instant, val center: Coordinate) : DomainEvent

/**
 * 立ち寄り中の場所が決まった（検出の立ち寄り中に場所を確保した・今ここを立ち寄りで場所を選んだ）。
 * ポリシーが、名前をまだ引いていなければ後で引くよう積む（→ `RequestPlaceNamePolicy`）。
 */
data class StayPlaceAssigned(val trackId: TrackId, val placeId: PlaceId) : DomainEvent

/**
 * 記録中の立ち寄りが確定した（離れた・記録を終えた）。ポリシーが経路に立ち寄りを足す。
 *
 * @property placeId 滞在中に確保した場所。無ければ null で、ポリシーが [center] で確保する。
 */
data class StopEnded(val trackId: TrackId, val placeId: PlaceId?, val center: Coordinate, val period: StayPeriod, val note: Note?) : DomainEvent

/**
 * 立ち寄り中のために持っていた場所を使わなくなった（選び直した・やめた・手で始めた立ち寄りと重なった）。
 * ポリシーが、どこからも使われていなければ消す。
 *
 * @property createdForStay その立ち寄り中のために新しく作った場所か（自分で作った場所でも消してよい）。false なら、検出が作った場所だけ消す。
 */
data class StayPlaceReleased(val trackId: TrackId, val placeId: PlaceId, val createdForStay: Boolean) : DomainEvent

/** 記録を終えた（ポリシーが総移動距離を焼き込み、経路を閉じる → adr/0021）。 */
data class RecordingFinished(val trackId: TrackId, val endTime: Instant, val totalDistanceMeters: Double) : DomainEvent
