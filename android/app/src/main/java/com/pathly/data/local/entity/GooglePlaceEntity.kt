package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.uuid.Uuid

/**
 * Google Places が返した場所データ（place 単位）。ユーザー入力（places）とは分けて持つ。
 * 詳細は docs/designs/place-info-enrichment.md / adr/0001 を参照。
 *
 * **行がある＝Places API で確かめた施設**（[googlePlaceId] は非 null で、API が返した ID だけ。地図のアイコンの ID は入れない
 * → [GoogleMapPoiEntity]・adr/0083）。
 * 「叩いたが該当なし」は place_resolutions に行だけ残し、ここには作らない。
 * name/address/categoryId は POI に無ければ null。
 */
@Entity(
  tableName = "google_places",
  foreignKeys = [
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["placeId"],
      onDelete = ForeignKey.CASCADE,
    ),
    // カテゴリはマスタ（google_place_categories）を参照する。マスタは場所より長生きするので、
    // 場所を消してもカテゴリは残す（NO ACTION）。
    ForeignKey(
      entity = GooglePlaceCategoryEntity::class,
      parentColumns = ["id"],
      childColumns = ["categoryId"],
    ),
  ],
  // FK の親を消すときの走査と、カテゴリ別の絞り込みのために索引を張る。
  // googlePlaceId は **UNIQUE**。同じ施設を 2 つの place が持つと「この施設の place はどれか」の
  // 答えがブレるので、DB で作らせない（→ adr/0025）。
  indices = [
    Index(value = ["categoryId"]),
    Index(value = ["googlePlaceId"], unique = true),
  ],
)
data class GooglePlaceEntity(
  @PrimaryKey
  val placeId: Uuid,
  /** 見つかった Google の place ID。Place Details 取得の参照キーにもなる。 */
  val googlePlaceId: String,
  /** Google の施設名（displayName）。 */
  val name: String? = null,
  /** Google の住所（formattedAddress）。 */
  val address: String? = null,
  /** Google のカテゴリ（[GooglePlaceCategoryEntity] の id）。未解決・業種なしは null。 */
  val categoryId: Uuid? = null,
  /**
   * Google が持つその施設の代表点（LOCATION）。**表示にだけ使う**（→ adr/0023）。
   * [PlaceEntity] の座標（同定に使うアンカー）は書き換えない。取れなければ null で、
   * そのときの表示はアンカーに落ちる。
   */
  val latitude: Double? = null,
  val longitude: Double? = null,
)
