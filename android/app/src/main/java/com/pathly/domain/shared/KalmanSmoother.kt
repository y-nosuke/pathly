package com.pathly.domain.shared

import kotlin.math.cos
import kotlin.math.hypot

/**
 * 途切れていない 1 区間を、等速モデルのカルマンフィルタと後ろ向きの平滑化（RTS）で補正する（→ docs/designs/smoothing.md・adr/0096）。
 * [TrackSmoother] の中身で、呼ぶのはそこだけ。
 *
 * 状態は東西・南北の位置（m）と速度（m/s）。2 つの向きは観測の誤差も時間の進み方も同じなので、誤差の共分散は 1 組を共有する。
 */
internal object KalmanSmoother {

  /** これより良い accuracy は、この値とみなす（m）。1 点を信じすぎないため。 */
  private const val MIN_ACCURACY_METERS = 3.0

  /** 始め（とやり直したとき）の速度の分からなさ（m/s の標準偏差）。新幹線の速さで始まる区間の点も、外れ値に見えない幅にする。 */
  private const val INITIAL_SPEED_SIGMA_MPS = 30.0

  /** 続けてこの点数を外れ値にしたら、次に外れた点からやり直す（本当に移動していたときに、置いていかれたままにしない）。 */
  private const val MAX_CONSECUTIVE_REJECTS = 2

  /** 外れた点でも、最後に使った点より accuracy がこの倍数以上良ければ、そちらを信じてすぐやり直す。 */
  private const val TRUSTED_ACCURACY_RATIO = 2.0

  /** 受け入れるとこれより速く進むことになる点は、外れ値とみなす（m/s）。新幹線（約 89 m/s）は通し、行き過ぎる線を作らない。 */
  private const val MAX_SPEED_MPS = 100.0

  private const val METERS_PER_DEGREE_LATITUDE = 110_540.0
  private const val METERS_PER_DEGREE_LONGITUDE_AT_EQUATOR = 111_320.0

  private class State(val east: Double, val eastSpeed: Double, val north: Double, val northSpeed: Double)

  /** 誤差の共分散（位置・位置と速度・速度）。 */
  private class Covariance(val position: Double, val cross: Double, val speed: Double)

  /** 1 点ぶんの前向きの結果。[predicted]・[predictedCovariance] は、この点を見る前の見込み。 */
  private class Step(
    val seconds: Double,
    val predicted: State,
    val predictedCovariance: Covariance,
    val filtered: State,
    val filteredCovariance: Covariance,
    /** この点からやり直した（前の点とのつながりを使わない）。 */
    val restarted: Boolean = false,
  )

  /**
   * [segment] の各点の位置を補正して返す（点の数と時刻は変えない。[segment] は 1 点以上）。
   *
   * @param lookahead 各点を、その何点先までを使って決めるか。null なら区間の最後まで（記録を終えた後）。
   *   値を渡すと、後から点が増えても、先が [lookahead] 点そろった点の結果は変わらない（記録中）。
   */
  fun smooth(segment: List<GpsPoint>, params: SmoothingParams, lookahead: Int?): List<GpsPoint> {
    val origin = segment.first()
    val metersPerDegreeLongitude = METERS_PER_DEGREE_LONGITUDE_AT_EQUATOR * cos(Math.toRadians(origin.latitude))
    val east = DoubleArray(segment.size) { (segment[it].longitude - origin.longitude) * metersPerDegreeLongitude }
    val north = DoubleArray(segment.size) { (segment[it].latitude - origin.latitude) * METERS_PER_DEGREE_LATITUDE }

    val steps = filter(segment, east, north, params)
    val states = if (lookahead == null) {
      backward(steps, from = steps.lastIndex, to = 0)
    } else {
      List(steps.size) { i -> backward(steps, from = minOf(i + lookahead, steps.lastIndex), to = i).first() }
    }
    return segment.mapIndexed { i, point ->
      point.copy(
        latitude = origin.latitude + states[i].north / METERS_PER_DEGREE_LATITUDE,
        longitude = origin.longitude + states[i].east / metersPerDegreeLongitude,
      )
    }
  }

  /**
   * 前向き: 前の状態から次の位置を見込み、観測を accuracy に応じた重みで混ぜる。見込みから大きく外れた観測は使わない。
   *
   * 外れた点が続いた・急に精度の良い点が来たときは、その点から速度を忘れてやり直す。見込みとの差を速度とみなして混ぜると、
   * 速度が大きくなりすぎて、その先の線が何 km も行き過ぎるため。
   */
  private fun filter(segment: List<GpsPoint>, east: DoubleArray, north: DoubleArray, params: SmoothingParams): List<Step> {
    fun startState(i: Int) = State(east[i], 0.0, north[i], 0.0)
    fun startCovariance(i: Int) = Covariance(variance(segment[i]), 0.0, INITIAL_SPEED_SIGMA_MPS * INITIAL_SPEED_SIGMA_MPS)
    val steps = ArrayList<Step>(segment.size)
    steps.add(Step(0.0, startState(0), startCovariance(0), startState(0), startCovariance(0)))
    var rejected = 0
    var repeated = 0
    var usedVariance = variance(segment[0])
    for (i in 1 until segment.size) {
      val previous = steps.last()
      val dt = (segment[i].timestamp.time - segment[i - 1].timestamp.time) / 1000.0
      val s = previous.filtered
      val p = previous.filteredCovariance
      val predicted = State(s.east + s.eastSpeed * dt, s.eastSpeed, s.north + s.northSpeed * dt, s.northSpeed)
      val q = params.accelerationMps2 * params.accelerationMps2
      val predictedCovariance = Covariance(
        position = p.position + 2 * dt * p.cross + dt * dt * p.speed + q * dt * dt * dt * dt / 4,
        cross = p.cross + dt * p.speed + q * dt * dt * dt / 2,
        speed = p.speed + q * dt * dt,
      )
      // 屋内などでは、同じ古い位置が何度も届く。新しい観測ではないので、続くほど信用を下げる（下げないと「確かに止まっている」と思い込む）。
      repeated = if (east[i] == east[i - 1] && north[i] == north[i - 1]) repeated + 1 else 0
      val observationVariance = variance(segment[i]) * (repeated + 1) * (repeated + 1)
      val innovationVariance = predictedCovariance.position + observationVariance
      val eastError = east[i] - predicted.east
      val northError = north[i] - predicted.north
      val positionGain = predictedCovariance.position / innovationVariance
      val speedGain = predictedCovariance.cross / innovationVariance
      val filtered = State(
        east = predicted.east + positionGain * eastError,
        eastSpeed = predicted.eastSpeed + speedGain * eastError,
        north = predicted.north + positionGain * northError,
        northSpeed = predicted.northSpeed + speedGain * northError,
      )
      val outlier = (eastError * eastError + northError * northError) / innovationVariance > params.gateSigma * params.gateSigma ||
        hypot(filtered.eastSpeed, filtered.northSpeed) > MAX_SPEED_MPS
      val trusted = observationVariance * TRUSTED_ACCURACY_RATIO * TRUSTED_ACCURACY_RATIO <= usedVariance
      if (outlier && !trusted && rejected < MAX_CONSECUTIVE_REJECTS) {
        rejected++
        steps.add(Step(dt, predicted, predictedCovariance, predicted, predictedCovariance))
        continue
      }
      rejected = 0
      usedVariance = observationVariance
      if (outlier) {
        steps.add(Step(dt, predicted, predictedCovariance, startState(i), startCovariance(i), restarted = true))
        continue
      }
      val filteredCovariance = Covariance(
        position = (1 - positionGain) * predictedCovariance.position,
        cross = (1 - positionGain) * predictedCovariance.cross,
        speed = predictedCovariance.speed - speedGain * predictedCovariance.cross,
      )
      steps.add(Step(dt, predicted, predictedCovariance, filtered, filteredCovariance))
    }
    return steps
  }

  /** 後ろ向き（RTS）: [from] の点から [to] の点まで戻りながら、先の点の情報を反映する。返すのは [to]〜[from] の状態。 */
  private fun backward(steps: List<Step>, from: Int, to: Int): List<State> {
    val result = ArrayList<State>(from - to + 1)
    var next = steps[from].filtered
    result.add(next)
    for (i in from - 1 downTo to) {
      next = backwardStep(steps[i], steps[i + 1], next)
      result.add(next)
    }
    result.reverse()
    return result
  }

  private fun backwardStep(current: Step, following: Step, smoothedFollowing: State): State {
    if (following.restarted) return current.filtered
    val p = current.filteredCovariance
    val predicted = following.predictedCovariance
    val determinant = predicted.position * predicted.speed - predicted.cross * predicted.cross
    if (determinant <= 1e-9) return current.filtered
    // 利得 = P Fᵀ (次の見込みの共分散)⁻¹
    val m11 = p.position + p.cross * following.seconds
    val m12 = p.cross
    val m21 = p.cross + p.speed * following.seconds
    val m22 = p.speed
    val g11 = (m11 * predicted.speed - m12 * predicted.cross) / determinant
    val g12 = (m12 * predicted.position - m11 * predicted.cross) / determinant
    val g21 = (m21 * predicted.speed - m22 * predicted.cross) / determinant
    val g22 = (m22 * predicted.position - m21 * predicted.cross) / determinant
    val s = current.filtered
    val dEast = smoothedFollowing.east - following.predicted.east
    val dEastSpeed = smoothedFollowing.eastSpeed - following.predicted.eastSpeed
    val dNorth = smoothedFollowing.north - following.predicted.north
    val dNorthSpeed = smoothedFollowing.northSpeed - following.predicted.northSpeed
    return State(
      east = s.east + g11 * dEast + g12 * dEastSpeed,
      eastSpeed = s.eastSpeed + g21 * dEast + g22 * dEastSpeed,
      north = s.north + g11 * dNorth + g12 * dNorthSpeed,
      northSpeed = s.northSpeed + g21 * dNorth + g22 * dNorthSpeed,
    )
  }

  private fun variance(point: GpsPoint): Double {
    val accuracy = maxOf(point.accuracy.toDouble(), MIN_ACCURACY_METERS)
    return accuracy * accuracy
  }
}
