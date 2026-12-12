package com.pathly.domain.usecase

import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId

/**
 * 記録中の「立ち寄り中」が覚えている場所（メモリの状態。実装は data の `PlaceStopSession`）を差し替える口（つなぎ）。
 *
 * 場所をまとめると、消える場所を覚えている記録中の滞在は、残る場所を使うように差し替える（消えた id で立ち寄りを作らない）。
 * 記録中の状態はまだ記録の集約に移っていないので、ポリシーにはせず、まとめるアプリケーションサービスが
 * コミットの後（`afterCommit`）に呼び、取り消したら（`afterUndo`）戻す。記録の集約ができたら（#368）、記録の集約へのポリシーに置き換える。
 */
interface LiveStopPlaces {

  /** [from] を覚えている記録中の滞在を [into] に差し替え、差し替えた経路を返す（取り消しで戻す先）。 */
  fun repoint(from: PlaceId, into: PlaceId): Set<TrackId>

  /** [repoint] を戻す。[trackIds] の経路の滞在が今も [into] を覚えていれば [from] に戻す（その後に別の滞在になっていれば触らない）。 */
  fun restore(trackIds: Set<TrackId>, from: PlaceId, into: PlaceId)

  /** 記録中の滞在（検出の立ち寄り中・今ここを立ち寄り）が [placeId] を覚えているか（まだ立ち寄りの行が無いので、消すと保存で外部キーの違反になる）。 */
  fun holds(placeId: PlaceId): Boolean
}
