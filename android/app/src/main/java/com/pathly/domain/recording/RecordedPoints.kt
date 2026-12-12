package com.pathly.domain.recording

import com.pathly.domain.model.GpsPoint
import com.pathly.domain.shared.TrackId
import java.time.Instant

/**
 * 記録の点の列（GPS の生の点・補正の点。どちらも書き足すだけ → adr/0069）。実装は data（`gps_points`・`smoothed_points`）。
 *
 * 生の点は事実なので、Unit of Work の前に単独のトランザクションで書く（[appendRaw]）。その後の Unit of Work が失敗しても点は残り、
 * 次のバッチで追いつく。補正の点は [PointsRecorded] を受ける投影のポリシーだけが書く（[appendSmoothed]）。
 */
interface RecordedPoints {

  /** 生の点を書き足す（自分のトランザクションで。Unit of Work の中で呼ばない）。 */
  suspend fun appendRaw(trackId: TrackId, points: List<GpsPoint>)

  /** [trackId] の生の点（時刻の順）。 */
  suspend fun raw(trackId: TrackId): List<GpsPoint>

  /** 保存済みの補正の点の数。 */
  suspend fun smoothedCount(trackId: TrackId): Int

  /** 保存済みの補正の点のうち、[after] より後のもの（時刻の順）。[after] が null なら全部。 */
  suspend fun smoothedAfter(trackId: TrackId, after: Instant?): List<GpsPoint>

  /** 補正の点を書き足す（通し番号は [firstSeq] から）。 */
  suspend fun appendSmoothed(trackId: TrackId, firstSeq: Int, points: List<GpsPoint>)
}
