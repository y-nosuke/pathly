package com.pathly.data.repository

import com.pathly.domain.model.Stop
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.usecase.LiveStopPlaces
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所と立ち寄りの 3 つの窓口（[LiveStopRepositoryImpl]・[StopRepositoryImpl]・[PlaceRepositoryImpl]）が共有する、
 * ロックとメモリ上の状態（→ adr/0049）。
 *
 * 1 回の操作が複数の状態をまたぐ（場所をまとめると、記録中の場所を差し替える → [LiveStopPlaces]）ので、
 * ロックは 1 つだけにする。**状態に触るのは必ず [mutex] の下**。[mutex] は再入できないので、ロックを持ったまま
 * 別の窓口の公開メソッドを呼ばない（共通の処理は [PlaceOperations] を直接呼ぶ）。
 * どの状態もプロセスが終われば消える。
 */
@Singleton
class PlaceStopSession @Inject constructor() : LiveStopPlaces {

  /** 記録中の検出・保存・命名と、立ち寄り・場所の編集を直列化する。 */
  val mutex = Mutex()

  /** 記録中の「立ち寄り中」（[com.pathly.domain.repository.LiveStopRepository.currentStop] の元）。 */
  val currentStop = MutableStateFlow<Stop?>(null)

  // 記録中に確定・追記した立ち寄りの「最後の departure（ミリ秒）」をトラック単位で覚える。
  // これを削除では下げずセッション中は単調増加させることで、ユーザーが記録中に削除した
  // 立ち寄りを、検出（GPSは変わらないので同じ結果になる）が再挿入して復活させないようにする。
  val detectionHighWaterMillis = mutableMapOf<Long, Long>()

  // いま滞在中の立ち寄りに確保した place を、トラック単位で覚える（→ adr/0023）。
  // **ひとつの滞在につき確保は1回**。位置バッチは既定10秒ごとに届くので、毎回確保しにいくと
  // 同じ滞在で place と Places 呼び出しが積み上がる。滞在の同一性は「クラスタの到着時刻」で見る
  // （クラスタが伸びても到着時刻は動かない）。離脱・確定・記録終了で捨てる。
  val liveStopPlaces = mutableMapOf<Long, LiveStopPlace>()

  // 「今ここを立ち寄り」で手で始めた立ち寄り中（トラック単位・メモリだけ）。あるあいだは検出の立ち寄り中より優先し、
  // 同じ時間帯に検出した立ち寄りは保存しない（二重にしない）。
  val manualLiveStops = mutableMapOf<Long, ManualLiveStop>()

  /**
   * 滞在中に覚えていたのが統合された側なら、寄せ先に差し替える（消えた id を使い続けない）。差し替えた経路を返す。
   * 呼ぶのは場所をまとめるアプリケーションサービスのコミットの後（[mutex] の下）。
   */
  override fun repoint(from: PlaceId, into: PlaceId): Set<TrackId> = replaceLivePlace(liveTracks = null, from.value, into.value)

  /** [repoint] を取り消す（[trackIds] の経路で、今も [into] を覚えている滞在だけ [from] に戻す）。 */
  override fun restore(trackIds: Set<TrackId>, from: PlaceId, into: PlaceId) {
    replaceLivePlace(trackIds.mapTo(HashSet()) { it.value }, into.value, from.value)
  }

  override fun holds(placeId: PlaceId): Boolean = liveStopPlaces.values.any { it.placeId == placeId.value } || manualLiveStops.values.any { it.placeId == placeId.value }

  /** [liveTracks]（null なら全部）の経路の滞在で、[oldPlaceId] を覚えているものを [newPlaceId] に差し替え、差し替えた経路を返す。 */
  private fun replaceLivePlace(liveTracks: Set<Long>?, oldPlaceId: Long, newPlaceId: Long): Set<TrackId> {
    val replaced = mutableSetOf<TrackId>()
    for ((trackId, live) in liveStopPlaces.toList()) {
      if (live.placeId != oldPlaceId || (liveTracks != null && trackId !in liveTracks)) continue
      liveStopPlaces[trackId] = LiveStopPlace(live.arrivalMillis, newPlaceId)
      replaced += TrackId(trackId)
    }
    for ((trackId, live) in manualLiveStops.toList()) {
      if (live.placeId != oldPlaceId || (liveTracks != null && trackId !in liveTracks)) continue
      manualLiveStops[trackId] = live.copy(placeId = newPlaceId)
      replaced += TrackId(trackId)
    }
    return replaced
  }

  /** 滞在中に先行確保した place（[arrivalMillis] がその滞在の同一性）。 */
  class LiveStopPlace(val arrivalMillis: Long, val placeId: Long)

  /** 「今ここを立ち寄り」で手で始めた立ち寄り中（→ [LiveStopRepositoryImpl.startLiveStop]）。離れるか記録を止めると確定する。 */
  data class ManualLiveStop(
    val placeId: Long,
    val arrivalTime: Date,
    val anchorLatitude: Double,
    val anchorLongitude: Double,
    /** 最後に押した地点の半径の中にいた時刻（確定したときの出発）。 */
    val lastInsideTime: Date,
    /** この立ち寄り中のために場所を新しく作ったか（選び直したときに片付ける）。 */
    val createdPlace: Boolean = false,
    /** 半径の外に出た時刻（中に戻ると null）。外にいるのが一定時間続いたら確定する。 */
    val outsideSince: Date? = null,
    /** 立ち寄り中に付けたメモ（確定した立ち寄りに入る）。 */
    val note: String? = null,
    /** やめた（誤検知の取り消し）。表示も保存もしないが、離れるまで同じ滞在を検出に立ち寄りにさせない。 */
    val dismissed: Boolean = false,
  )
}
