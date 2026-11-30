package com.pathly.presentation.common

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// 画面に出す数字の書き方（→ docs/designs/ui.md の「数字・日付の書き方」）。日付・時刻は util.DateFormatters。
//
// - km・m のようなアルファベットの単位は、数字との間に半角の空きを入れる（「1.8 km」「約 120 m」）。
// - 回・件・分・時間などの日本語の単位は詰める（「12回」「立ち寄り3件」「2時間15分」）。
// - 並べるときの区切りは [LIST_SEPARATOR]（前後に半角の空き）。

/** 1 行に並べるまとまりの区切り（「9:05–15:20 ・ 1.8 km ・ 立ち寄り3件」）。 */
internal const val LIST_SEPARATOR = " ・ "

/** 距離を小数 1 桁の km で（「1.8 km」）。 */
internal fun formatKm(meters: Double): String = String.format(Locale.ROOT, "%.1f km", meters / 1000.0)

/** 合計の距離。100 km 以上は小数を落として 3 桁区切り（「3,815 km」）、それより短ければ小数 1 桁（「4.3 km」）。 */
internal fun formatTotalKm(meters: Double): String {
  val km = meters / 1000.0
  return if (km >= 100) String.format(Locale.ROOT, "%,d km", km.roundToLong()) else formatKm(meters)
}

/** 記録中の距離。進みが 10 m ごとに見えるよう、小数 2 桁（「1.83 km」）。 */
internal fun formatRecordingKm(meters: Double?): String = String.format(Locale.ROOT, "%.2f km", (meters ?: 0.0) / 1000.0)

/** おおよその距離を 10 m 単位で（「約 120 m」）。10 m 未満は「10 m 以内」。 */
internal fun formatApproxMeters(meters: Double): String = if (meters < 10.0) "10 m 以内" else "約 ${(meters / 10.0).roundToInt() * 10} m"

/** 時間の長さを「2時間15分」「45分」「3時間」で（0 分は省く）。 */
internal fun formatDuration(minutes: Long): String {
  val h = minutes / 60
  val m = minutes % 60
  return when {
    h == 0L -> "${m}分"
    m == 0L -> "${h}時間"
    else -> "${h}時間${m}分"
  }
}

/** [formatDuration] の Int 版。 */
internal fun formatDuration(minutes: Int): String = formatDuration(minutes.toLong())

/** 立ち寄りの滞在（「滞在45分」「滞在2時間15分」）。 */
internal fun formatStay(minutes: Int): String = "滞在" + formatDuration(minutes)
