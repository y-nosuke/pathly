package com.pathly.domain.place

import com.pathly.domain.shared.AggregateRepository
import com.pathly.domain.shared.PlaceId

/**
 * 場所の集約の Repository（読む・保存する・消すだけ → [AggregateRepository]）。実装は data（Room の `places`・`google_places`・
 * `place_resolutions`・`wishlist`・`visited_places`・`wishlist_fulfillments`）。
 *
 * 前の窓口 `com.pathly.domain.repository.PlaceRepository`（場所の確保・名前の解決・まとめる）とは別物。
 * 両方が要るファイルでは、前の側を `import ... as` で別名にする。
 */
interface PlaceRepository : AggregateRepository<PlaceId, Place>
