package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pathly.domain.shared.newUuid
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 場所そのもの。経路とは独立して管理する（docs/designs/places-and-stops.md）。
 * ユーザー入力（自分で付けた名前・メモ）と座標だけを持つ。Google 由来の名前・住所・カテゴリは
 * google_places に分離する（docs/designs/place-info-enrichment.md / adr/0001）。
 */
@Entity(
  tableName = "places",
  // 近傍検索（同一場所の判定・近接確認）が全表走査にならないよう座標に索引を張る。
  // 記録中は位置バッチごとに引かれるため、場所が増えるほど効いてくる。
  indices = [Index(value = ["latitude", "longitude"])],
)
data class PlaceEntity(
  @PrimaryKey
  val id: Uuid = newUuid(),
  /** 自分で付けた名前（null=未命名。Google 由来の名前は入れない）。 */
  val name: String? = null,
  /**
   * 同定に使う**アンカー**。行を作る瞬間に決まり、**自動処理では二度と書き換えない**（→ adr/0023）。
   * 出どころは行の生まれ方で違う（GPS 重心・地図アイコン・施設の座標・指した点）が、
   * 大事なのは出どころではなく**あとから動かないこと**。動かすと「自分で作った place を
   * 次の確保で見つけられず無限に増える」。表示に使う座標は [GooglePlaceEntity] 側に持つ。
   */
  val latitude: Double,
  val longitude: Double,
  /** 場所のメモ（「行きたい」登録と独立に持てる。null/空=メモ無し）。 */
  val note: String? = null,
  /**
   * 由来（[com.pathly.domain.place.PlaceSource] の名前）。"DETECTED"=自動検出 / "USER"=ユーザー登録。
   * 自動回収は "DETECTED" のみ対象（"USER" は意図的なので自動では消さない）。既定は安全側の "USER"。
   */
  val source: String = "USER",
  val createdAt: Date = Date(),
  val updatedAt: Date = Date(),
  /**
   * 地域（国・都道府県・市区町村）。アンカー座標から Geocoder で引いて、作った後に裏で書き足す（→ adr/0029）。
   * アンカーは動かないので、一度引いたら変わらない。[regionResolvedAt] が null ならまだ引いていない。
   * 引いたが分からなかった（海の上など）ときは、[regionResolvedAt] だけ入れてほかは null のまま。
   * [countryCode] は ISO 3166-1 の 2 文字。海外の場所の [prefecture] には州などが入る（絞り込みには使わない）。
   */
  val prefecture: String? = null,
  val city: String? = null,
  val regionResolvedAt: Date? = null,
  val countryCode: String? = null,
)
