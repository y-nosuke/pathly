package com.pathly.domain.query

import com.pathly.domain.model.Stop
import kotlinx.coroutines.flow.Flow

/**
 * 記録された立ち寄り（stops）の読み出し（実装は data）。書き込み（足す・直す・まとめる・消す・取り消す）は経路の集約と
 * そのアプリケーションサービス（`StopEditUseCase`・`AddManualStopUseCase`）、再解析の候補は `DetectMissingStopsUseCase`。
 * 記録中の立ち寄り中は [RecordingQueries]、場所そのもの（places）は [PlaceQueries]。
 */
interface StopQueries {

  /** 経路の立ち寄り一覧（場所つき）をリアクティブに取得する。 */
  fun getStopsForTrack(trackId: Long): Flow<List<Stop>>
}
