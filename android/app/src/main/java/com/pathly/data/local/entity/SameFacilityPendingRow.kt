package com.pathly.data.local.entity

import kotlin.uuid.Uuid

/**
 * 同じ施設の相手がいて、まとめるか別のまま残すかをまだ決めていない場所（→ adr/0037）。
 * [placeName] / [otherName] は表示名（自分で付けた名前 → Google の名前 → 住所）。どれも無ければ null。
 */
data class SameFacilityPendingRow(
  val placeId: Uuid,
  val placeName: String?,
  val otherPlaceId: Uuid,
  val otherName: String?,
)
