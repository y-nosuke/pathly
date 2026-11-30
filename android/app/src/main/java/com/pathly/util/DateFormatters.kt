package com.pathly.util

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * 画面表示用の日時フォーマット。
 *
 * 以前は `SimpleDateFormat` のインスタンスを object の val で共有していたが、
 * これには2つの問題があった。
 *  - `SimpleDateFormat` は**スレッド安全でない**のに、singleton を各所から呼んでいた
 *  - `Locale.getDefault()` をクラス初期化時に固定するため、実行中にロケールを変えても追随しない
 *
 * [DateTimeFormatter] は不変・スレッド安全なので共有でき、ロケールとタイムゾーンは
 * 整形のたびに現在値を適用する（[withLocale] / [withZone] はパターンを解析し直さない）。
 *
 * 画面に出す日付には曜日を添える（平日か休日か・何曜日のお出掛けかをすぐ分かるように）。
 * 曜日はアプリの文言に合わせて**日本語に固定**する（端末の言語が英語でも「(日)」。文言が日本語で固定のため）。
 *
 * 書き方の決まり（→ docs/designs/ui.md の「数字・日付の書き方」）: 月・日・時は 0 を補わない（「11/8」「9:05」）。
 * 一覧や行の中の日付は今年なら年を省く。秒は開発用の表示（地点の一覧・クラッシュの記録）にだけ出す。
 */
object DateFormatters {

  private val TIME_WITH_SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss")
  private val SHORT_TIME = DateTimeFormatter.ofPattern("H:mm")
  private val DATE = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)
  private val MONTH_DAY = DateTimeFormatter.ofPattern("M/d(E)", Locale.JAPANESE)
  private val YEAR_MONTH_DAY = DateTimeFormatter.ofPattern("yyyy/M/d(E)", Locale.JAPANESE)
  private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

  /** 秒までの時刻（HH:mm:ss）。開発用の表示（地点の一覧・クラッシュの記録）だけで使う。 */
  fun timeWithSeconds(date: Date): String = TIME_WITH_SECONDS.render(date)

  /** 時刻（H:mm。例: 9:05）。 */
  fun shortTime(date: Date): String = SHORT_TIME.render(date)

  /** 曜日つきの日付の長い書き方（yyyy年M月d日(E)。例: 2026年11月8日(日)）。経路の見出し・名前の初期値に使う。 */
  fun date(date: Date): String = DATE.renderInJapanese(date)

  /** 曜日つきの日付（M/d(E)。今年でなければ yyyy/M/d(E)。例: 11/8(日)・2025/11/8(土)）。一覧・行の中に使う。 */
  fun shortDate(date: Date, today: LocalDate = LocalDate.now()): String = shortDate(date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate(), today)

  /** [shortDate] の日付（[LocalDate]）版。 */
  fun shortDate(date: LocalDate, today: LocalDate = LocalDate.now()): String = if (date.year == today.year) MONTH_DAY.format(date) else YEAR_MONTH_DAY.format(date)

  /** ファイル名に入れる日時（yyyyMMdd-HHmm）。 */
  fun fileStamp(date: Date): String = FILE_STAMP.render(date)

  private fun DateTimeFormatter.render(date: Date): String = withLocale(Locale.getDefault())
    .withZone(ZoneId.systemDefault())
    .format(date.toInstant())

  // 曜日の名前を日本語に固定する（ロケールは差し替えない）。
  private fun DateTimeFormatter.renderInJapanese(date: Date): String = withZone(ZoneId.systemDefault()).format(date.toInstant())
}
