package com.pathly.domain.recording

import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackId
import java.time.Instant

/**
 * 記録の点の列（GPS の生の点・補正の点 → adr/0069）。実装は data（`gps_points`・`smoothed_points`）。
 *
 * 生の点は事実なので、Unit of Work の前に単独のトランザクションで書く（[appendRaw]）。その後の Unit of Work が失敗しても点は残り、
 * 次のバッチで追いつく。補正の点は投影のポリシー（`SmoothedPointsProjection`）だけが書く。記録中は [PointsRecorded] で書き足し（[appendSmoothed]）、
 * 記録を終えたとき（[PointsSmoothed]）と終えた経路の作り直し（`com.pathly.domain.track.TrackResmoothed`）は丸ごと差し替える（[replaceSmoothed]）。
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

  /**
   * 補正の点を丸ごと差し替える（記録を終えたときの平滑化・終えた経路の作り直し → adr/0022・adr/0096）。消してから入れ直すのを 1 つのトランザクションで行う
   * （消した直後に落ちて 0 行のまま残さないため）。
   */
  suspend fun replaceSmoothed(trackId: TrackId, points: List<GpsPoint>)
}
