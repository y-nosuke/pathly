package com.pathly.domain.shared

import com.pathly.domain.model.Geo

/**
 * 座標（緯度・経度）。範囲の外（NaN を含む）は作れない。
 *
 * 距離の計算は [Geo] に一本化してあるので、ここはそれを呼ぶだけ（計算を 2 か所に持たない）。
 * 例外のメッセージに値は入れない（座標をログに出さない → docs/designs/logging.md）。
 */
data class Coordinate(val latitude: Double, val longitude: Double) {
  init {
    require(latitude in -90.0..90.0) { "緯度が -90〜90 の外" }
    require(longitude in -180.0..180.0) { "経度が -180〜180 の外" }
  }

  /** [other] までの距離（メートル）。 */
  fun distanceTo(other: Coordinate): Double = Geo.distanceMeters(latitude, longitude, other.latitude, other.longitude)
}
