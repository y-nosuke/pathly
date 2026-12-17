package com.pathly.domain.query

import com.pathly.domain.place.PlaceCategoryFacet
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.shared.Geo
import com.pathly.domain.shared.GpsPoint
import com.pathly.domain.shared.TrackSegments
import com.pathly.domain.shared.TrackSmoother
import java.util.Date
import kotlin.uuid.Uuid

data class TrackView(
  val id: Uuid,
  val startTime: Date,
  val endTime: Date?,
  val isActive: Boolean,
  /** ユーザーが付けた経路名。null/空なら未命名。 */
  val name: String? = null,
  /** お気に入り登録フラグ。 */
  val isFavorite: Boolean = false,
  /** この経路の立ち寄り件数（一覧の件数表示・並べ替え用。リポジトリが集計して渡す）。 */
  val stopCount: Int = 0,
  /** この経路で立ち寄った場所の業種（一覧の絞り込み用。リポジトリが集計して渡す。一覧以外では空）。 */
  val stopCategories: Set<PlaceCategoryFacet> = emptySet(),
  /** この経路で立ち寄った場所の地域（一覧の絞り込み用。リポジトリが集計して渡す。一覧以外では空）。 */
  val stopRegions: Set<PlaceRegion> = emptySet(),
  val points: List<GpsPoint> = emptyList(),
  /**
   * この経路の生GPS点の件数。履歴一覧は点をロードしないので集計値を受け取る。
   * 点を読み込む経路（詳細・記録中）では [points] の件数と一致する。
   */
  val pointCount: Int = points.size,
  /**
   * 保存済みの総移動距離（メートル）。記録の確定時に焼き込まれる。
   * null（記録中・v11 以前の未計算）なら [points] から都度計算する。
   */
  val storedDistanceMeters: Double? = null,
  val createdAt: Date,
  val updatedAt: Date,
  /**
   * 保存済みの補正後点列（smoothed_points）。リポジトリが読み込んで渡す。
   * null または空なら [points] から都度計算にフォールバックする（docs/designs/gps-smoothing.md）。
   */
  val smoothedOverride: List<GpsPoint>? = null,
) {
  /** 名前が付いているか（空白のみは未命名扱い）。 */
  val hasName: Boolean
    get() = !name.isNullOrBlank()

  /**
   * ノイズ補正後の点列（非破壊・表示や距離計算に使う）。原データ [points] は保持する。
   * 保存済みがあればそれを、無ければ都度計算した結果を使う。
   */
  val smoothedPoints: List<GpsPoint>
    get() = smoothedOverride?.takeIf { it.isNotEmpty() } ?: computedSmoothedPoints

  private val computedSmoothedPoints: List<GpsPoint> by lazy { TrackSmoother.smooth(points) }

  /**
   * 補正後の点列を、**途切れていない区間ごと**に分けたもの。地図の線も距離もこの単位で扱う。
   *
   * GPS が取れない時間帯（長いトンネル・アプリの更新や強制終了）の前後を 1 本に繋ぐと、
   * 通っていない直線が描かれ距離にも乗ってしまうため（→ adr/0022）。
   *
   * [computedSmoothedPoints] と同じく lazy にしてある。詳細画面は 1 回の描画で距離も内訳も
   * 途切れの有無も引くので、その都度切り直すと全点ぶんのリストを作り直すことになる。
   */
  val smoothedSegments: List<List<GpsPoint>> by lazy { TrackSegments.split(smoothedPoints) }

  /** 途切れた箇所の数（区間の数 - 1）。 */
  val gapCount: Int
    get() = (smoothedSegments.size - 1).coerceAtLeast(0)

  /** 途切れ（欠落）を含む経路か。 */
  val hasGap: Boolean
    get() = gapCount > 0

  /** 実際に記録できた区間だけを合計した距離（メートル）。 */
  val measuredDistanceMeters: Double
    get() = smoothedSegments.sumOf { TrackSmoother.totalDistanceMeters(it) }

  /**
   * 取れなかった区間を、両端の直線距離で補った分（メートル）。
   *
   * 2 点間の実際の移動距離は、その 2 点を結ぶ最短距離を**必ず上回る**。したがってこれを足しても
   * 補完したぶんが過大になることはなく、足すほど下から近づく（→ adr/0022）。
   */
  val bridgedDistanceMeters: Double
    get() = smoothedSegments.zipWithNext { before, after ->
      Geo.distanceMeters(before.last(), after.first())
    }.sum()

  /**
   * 総移動距離（メートル）。確定済みなら保存値をそのまま使い、無ければ補正後の点列から計算する。
   * 記録できた分（[measuredDistanceMeters]）に、取れなかった区間の直線距離
   * （[bridgedDistanceMeters]）を足したもの。
   *
   * 保存値を優先するのが要点で、以前は一覧を描くたびに全経路を平滑化し直していた。
   * Flow が再発行するたびインスタンスが作り直されて [computedSmoothedPoints] の
   * lazy キャッシュも捨てられるため、記録中は10秒ごとに全履歴分を再計算していた。
   */
  val totalDistanceMeters: Double
    get() = storedDistanceMeters ?: (measuredDistanceMeters + bridgedDistanceMeters)
}
