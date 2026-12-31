package com.pathly.presentation.common

/**
 * 端での送りを、端に寄せ続けている時間で速める（よくある加速。離れた日へ運ぶときに長く待たせない）。
 * 送りの速さを求めるたびに [factor] を呼ぶ。少し（[gapMillis]）間が空いたら、寄せ直したとみなして初めの速さに戻す。
 * 寄せ始めは 1 倍で、[rampMillis] かけて [maxFactor] 倍まで上げる（初めはゆっくりで、行の間に合わせやすい）。
 */
internal class EdgeScrollAcceleration(
  private val clock: () -> Long,
  private val rampMillis: Long = 1_500,
  private val maxFactor: Float = 4f,
  private val gapMillis: Long = 250,
) {
  private var startedAt = 0L
  private var lastAt: Long? = null

  fun factor(): Float {
    val now = clock()
    if (lastAt.let { it == null || now - it > gapMillis }) startedAt = now
    lastAt = now
    val ramp = ((now - startedAt).toFloat() / rampMillis).coerceIn(0f, 1f)
    return 1f + (maxFactor - 1f) * ramp * ramp
  }
}
