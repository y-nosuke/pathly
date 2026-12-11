package com.pathly.domain.track

import com.pathly.domain.shared.AggregateRepository
import com.pathly.domain.shared.TrackId

/**
 * 経路の集約の Repository（読む・保存する・消すだけ → [AggregateRepository]）。実装は data（Room の `gps_tracks`・`stops`）。
 *
 * **`gps_tracks` と `stops` を書くのはここだけ**（記録の開始・終わり・総移動距離も）。ロックの外で同じ表を列ごとに書くと、
 * 丸ごとの保存で消えるため。GPS の点・補正の点は集約に入れない（→ adr/0069）。
 */
interface TrackRepository : AggregateRepository<TrackId, Track>
