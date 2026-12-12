package com.pathly.domain.repository

import com.pathly.domain.model.Stop
import com.pathly.domain.model.StopCandidate
import kotlinx.coroutines.flow.Flow

/**
 * 記録された立ち寄り（stops）の読み出し。書き込み（足す・直す・まとめる・消す・取り消す）は経路の集約とそのアプリケーションサービス
 * （`StopEditUseCase`・`AddManualStopUseCase` → docs/designs/domain-model.md の「経路」）。
 * 記録中の立ち寄り中は記録中の集約（`RecordingUseCase`・`LiveStopUseCase`・`RecordingQueries`）、場所そのもの（places）は [PlaceRepository]。
 * 詳細は docs/designs/places-and-stops.md を参照。分け方は adr/0049。
 */
interface StopRepository {

  /** 経路の立ち寄り一覧（場所つき）をリアクティブに取得する。 */
  fun getStopsForTrack(trackId: Long): Flow<List<Stop>>

  /**
   * 再解析（追加提案）: その track を検出し直し、既存の立ち寄りと**時間帯が重ならない**
   * 「一覧に無い」候補だけを返す。**永続化はしない（非破壊）**。到着時刻の昇順。
   * 各候補には**追加前の判断用の表示名**を添える（近くの命名済み place を再利用＝無料、
   * 無ければオンライン時のみ Places で1回。オフライン等は名前 null）。
   * 記録中に取りこぼした／誤って削除した立ち寄りを、ユーザーが選んで追加するために使う。
   */
  suspend fun detectMissingStops(trackId: Long): List<StopCandidate>
}
