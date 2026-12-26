package com.pathly.domain.query

import com.pathly.domain.place.PlaceCategory
import kotlin.uuid.Uuid

/**
 * 名前を借りるための場所の読み出し（再解析の候補の表示名 → `DetectMissingStopsUseCase`）。
 *
 * @property latitude 同定用のアンカー（距離はこれで測る → adr/0023）。
 * @property googleLatitude Google が持つ施設の代表点（表示用）。無ければ null。
 */
data class NamedPlace(
  val placeId: Uuid,
  val latitude: Double,
  val longitude: Double,
  val name: String?,
  val googleName: String?,
  val googleAddress: String?,
  val category: PlaceCategory?,
  val googlePlaceId: String?,
  val googleLatitude: Double?,
  val googleLongitude: Double?,
)
