package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.uuid.Uuid

/**
 * Google の地図に出ている施設のアイコン（POI）の ID と、それが指す場所（→ adr/0083）。
 *
 * アイコンを押すと地図の SDK が返す ID は、同じ施設でも Places API が返す ID（`google_places.googlePlaceId`）と違うことが多い。
 * 意味の違う 2 つの ID を同じ列に混ぜないため、表を分けて持つ。1 つの場所が複数持ちうる（ID は変わることがあり、場所をまとめると合わさる）。
 *
 * 場所に `google_places` の行が無くこの行だけがあれば、**まだ API で確かめていない施設**（通信できないときに登録した など）。
 */
@Entity(
  tableName = "google_map_pois",
  foreignKeys = [
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["placeId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["placeId"])],
)
data class GoogleMapPoiEntity(
  /** 地図のアイコンの ID。同じアイコンは 1 つの場所しか指さない。 */
  @PrimaryKey
  val mapPoiId: String,
  val placeId: Uuid,
  /** アイコンに出ていた施設名。API で確かめるまでの表示に使う。 */
  val name: String? = null,
)
