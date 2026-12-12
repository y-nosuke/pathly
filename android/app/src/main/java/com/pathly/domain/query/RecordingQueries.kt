package com.pathly.domain.query

import com.pathly.domain.model.Stop
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import kotlinx.coroutines.flow.Flow

/**
 * 記録中の集約の読み出し（実装は data の `recordings`）。画面の「立ち寄り中」と、場所を消す・回収する・まとめるときの
 * 「記録中の滞在が使っている場所」を引く。集約は通さない（→ docs/designs/domain-model.md の「読み出しの流れ」）。
 */
interface RecordingQueries {

  /**
   * 記録中の「立ち寄り中」（まだ保存していない立ち寄り。id は 0、出発は今のところの出発）。無ければ null。
   * 場所の名前を変えると、書き込み側から押し込まなくても流し直す。記録中の集約が複数ある（中断したまま残った経路がある）ときは、
   * いちばん新しい経路のもの。中断した経路のものを出さないのは受け手（記録画面はサービスが記録している経路に絞る）。
   */
  fun observeCurrentStop(): Flow<Stop?>

  /** 記録中の経路（記録の集約がある経路）。無ければ null。 */
  suspend fun recordingTrackId(): TrackId?

  /** [placeIds] のうち、記録中の滞在（検出・手で始めたもの）が使っている場所（まだ立ち寄りの行が無いので、消すと外部キーの違反になる）。 */
  suspend fun heldPlaces(placeIds: Collection<PlaceId>): Set<PlaceId>

  /** [placeId] の場所を使っている記録中の経路。 */
  suspend fun recordingsHolding(placeId: PlaceId): Set<TrackId>
}
