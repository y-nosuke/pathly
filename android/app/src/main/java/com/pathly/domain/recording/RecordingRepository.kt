package com.pathly.domain.recording

import com.pathly.domain.shared.AggregateRepository
import com.pathly.domain.shared.TrackId

/**
 * 記録中の集約の Repository（読む・保存する・消すだけ → [AggregateRepository]）。実装は data（Room の `recordings`）。
 * 記録中の集約の状態は全部 `recordings` にあり、メモリには持たない（→ adr/0072）。
 */
interface RecordingRepository : AggregateRepository<TrackId, Recording>
