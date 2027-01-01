package com.pathly.domain.shared

import kotlin.math.abs

/**
 * 補正パラメータ。既定値は [TrackSmoother] の定数。調整ツールで値を変えて
 * 見比べ、良い値が決まったら定数に反映する。
 */
data class SmoothingParams(
  val accelerationMps2: Double = TrackSmoother.ACCELERATION_MPS2,
  val gateSigma: Double = TrackSmoother.GATE_SIGMA,
)

/**
 * GPS軌跡のノイズを補正する（非破壊）。原データは変更せず、表示・距離計算用の
 * 補正後の点列を計算で返す。
 *
 * 飛んで戻る点を除き、等速モデルのカルマンフィルタ（観測の誤差は accuracy。見込みから大きく外れた観測は使わない）をかけて、
 * 全体を後ろ向きに平滑化する（[smooth]）。記録中の立ち寄りの検出には、確定した点が後から動かない [smoothLive] を使う（→ [KalmanSmoother]・docs/designs/smoothing.md・adr/0096）。
 * 残る点の時刻は変えない。
 */
object TrackSmoother {

  /** 見込んでおく速度の変わり方（m/s²）。大きいほど角と加減速に付いていき、小さいほど滑らかになる。 */
  const val ACCELERATION_MPS2 = 1.0

  /** 見込みから誤差の何倍より外れた観測を、外れ値として使わないか。 */
  const val GATE_SIGMA = 5.0

  /** 記録中に、各点を何点先まで見て確定するか。確定した点は、後から点が増えても変わらない。 */
  const val LIVE_LOOKAHEAD = 2

  /** accuracy がこれより悪い点は、測れていないとみなす（m）。衛星を見失った長い移動では、止まった位置のまま数 km〜100km まで悪くなる。 */
  private const val UNMEASURED_ACCURACY_METERS = 1000f

  /** 飛んで戻る点のまとまりとみなす、いちばん多い点数。 */
  private const val SPIKE_MAX_POINTS = 8

  /** 直前の点からこれより遠くへ出たものだけを、飛んだとみなす（m）。 */
  private const val SPIKE_MIN_METERS = 150.0

  /** 行った先が、戻った点と直前の点の間隔の何倍より遠ければ「戻った」とみなすか。 */
  private const val SPIKE_RETURN_RATIO = 3.0

  /**
   * 平滑化アルゴリズムの世代。保存済みの補正点（smoothed_points）がどの世代で作られたかを
   * 覚えておき、古ければ起動時に作り直す（→ adr/0022・adr/0096）。**作り直しが要る変更を入れたら上げる。**
   */
  const val GENERATION = 2

  /**
   * 記録を終えた経路の補正後の点列を、**途切れていない区間ごと**に返す。
   *
   * 区間で分けてから補正するのが要点。分けずにかけると、欠落をまたいで点どうしが混ざり、境目が大きくずれる（→ adr/0022）。
   * 測れていない点（[UNMEASURED_ACCURACY_METERS]）は、分ける前に除く。残すと、推測で埋めた線が実測の実線に見えるため。
   */
  fun smoothSegments(points: List<GpsPoint>, params: SmoothingParams = SmoothingParams()): List<List<GpsPoint>> {
    val measured = points.filter { it.accuracy <= UNMEASURED_ACCURACY_METERS }
    return TrackSegments.split(measured).map { segment ->
      if (segment.size < 3) segment else KalmanSmoother.smooth(removeSpikes(segment), params, lookahead = null)
    }
  }

  /**
   * [smoothSegments] を 1 本に繋げて返す（区間の境目が要るときは [smoothSegments] を使う）。測れた点が 1 つも無ければ空になる。
   */
  fun smooth(points: List<GpsPoint>, params: SmoothingParams = SmoothingParams()): List<GpsPoint> = smoothSegments(points, params).flatten()

  /**
   * 記録中の立ち寄りの検出に使う補正（地図の線と距離は、記録中も [smooth] で都度計算する → `TrackView.smoothedPoints`）。各点は [LIVE_LOOKAHEAD] 点先までで決めるので、末尾の [LIVE_LOOKAHEAD] 点より前は点が増えても変わらない。
   * 点は除かない（数は [points] と同じ）。飛んで戻る点は、戻ったことが分かるまで時間がかかるので、記録を終えたときに [smooth] で除く。
   */
  fun smoothLive(points: List<GpsPoint>, params: SmoothingParams = SmoothingParams()): List<GpsPoint> {
    if (points.size < 3) return points
    return TrackSegments.split(points).flatMap { segment ->
      if (segment.size < 3) segment else KalmanSmoother.smooth(segment, params, LIVE_LOOKAHEAD)
    }
  }

  /**
   * 離れてすぐ戻る点のまとまりを除く。外れ値のゲートは、精度が良いふりをした点が数点続くと付いていくことがあるので、
   * 戻ったことが分かる記録後はここで落とす。まとまりを除いた前後は 3 分以内（新しい途切れは作らない）。
   */
  private fun removeSpikes(segment: List<GpsPoint>): List<GpsPoint> {
    val kept = mutableListOf(segment.first())
    var i = 1
    while (i < segment.size) {
      val skip = spikeLength(kept.last(), segment, i)
      if (skip > 0) {
        i += skip
      } else {
        kept.add(segment[i])
        i++
      }
    }
    return kept
  }

  /** [from] から [before] の次に始まる、飛んで戻る点のまとまりの点数（無ければ 0）。 */
  private fun spikeLength(before: GpsPoint, segment: List<GpsPoint>, from: Int): Int {
    var length = 0
    var nearest = Double.MAX_VALUE
    for (count in 1..SPIKE_MAX_POINTS) {
      val back = segment.getOrNull(from + count) ?: break
      if (back.timestamp.time - before.timestamp.time >= TrackSegments.GAP_MILLIS) break
      nearest = minOf(nearest, Geo.distanceMeters(before, segment[from + count - 1]))
      val returned = SPIKE_RETURN_RATIO * Geo.distanceMeters(before, back)
      if (nearest > maxOf(SPIKE_MIN_METERS, returned, 2.0 * before.accuracy)) length = count
    }
    return length
  }

  /**
   * 点列の総移動距離（メートル）。**途切れも直線で結んで足す**。
   *
   * 2 点間の実際の移動距離は最短距離を必ず上回るので、**補完したぶんが過大になることはない**。
   * 足さないより実際に近づく（記録できた区間ぶんはノイズで上振れし得るので、合計が常に
   * 実際の下限になるわけではない → adr/0022）。
   */
  fun totalDistanceMeters(points: List<GpsPoint>): Double {
    if (points.size < 2) return 0.0
    var total = 0.0
    for (i in 1 until points.size) {
      total += Geo.distanceMeters(points[i - 1], points[i])
    }
    return total
  }

  /**
   * 曲がり角の合計（度）。連続する区間の進行方向の変化量を足し合わせたもの。
   * ノイズで経路がギザギザだと大きくなる（＝ジャギーさの指標）。補正で下がる。
   */
  fun totalTurningDegrees(points: List<GpsPoint>): Double {
    if (points.size < 3) return 0.0
    var total = 0.0
    for (i in 1 until points.size - 1) {
      val b1 = Geo.bearingDegrees(points[i - 1], points[i])
      val b2 = Geo.bearingDegrees(points[i], points[i + 1])
      var diff = abs(b2 - b1) % 360.0
      if (diff > 180.0) diff = 360.0 - diff
      total += diff
    }
    return total
  }
}
