package com.pathly.domain.place

import com.pathly.domain.shared.IdIssuingRepository
import com.pathly.domain.shared.PlaceId

/**
 * 場所の集約の Repository（読む・保存する・消す・新しい id を振るだけ → [IdIssuingRepository]）。実装は data（Room の `places`・`google_places`・
 * `place_resolutions`・`wishlist`・`visited_places`・`wishlist_fulfillments`）。
 *
 * 場所の読み出しは `com.pathly.domain.query.PlaceQueries`（集約は通さない）。
 */
interface PlaceRepository : IdIssuingRepository<PlaceId, Place>
