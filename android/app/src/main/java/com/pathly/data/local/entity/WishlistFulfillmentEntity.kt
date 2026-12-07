package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pathly.domain.model.WishFulfillmentSource
import java.util.Date

/**
 * 行きたいの履歴。行きたいに入れて、実際に行った 1 回ぶん。入れた後に立ち寄りが記録されたときのほか、
 * 記録の無い訪問を場所の編集で「記録なしで行った」として終えたときにも足す（→ adr/0064）。
 *
 * 行ったら wishlist の行を消してここへ移す。1 place に何行あってもよく、件数が「行きたいで行った回数」になる。
 * 行は作るだけで書き換えない。立ち寄りで終わった行は、終わらせた立ち寄りを指す（[stopId]）。その立ち寄りが消えた・
 * ほかの場所へ移った・到着が入れた日時より前になったら、行を消して行きたいに戻す（→ adr/0065）。
 */
@Entity(
  tableName = "wishlist_fulfillments",
  foreignKeys = [
    ForeignKey(
      entity = PlaceEntity::class,
      parentColumns = ["id"],
      childColumns = ["placeId"],
      onDelete = ForeignKey.CASCADE,
    ),
    ForeignKey(
      entity = StopEntity::class,
      parentColumns = ["id"],
      childColumns = ["stopId"],
      onDelete = ForeignKey.SET_NULL,
    ),
  ],
  indices = [Index(value = ["placeId"]), Index(value = ["stopId"])],
)
data class WishlistFulfillmentEntity(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  val placeId: Long,
  /** 行きたいだったときの優先度（0=低 / 1=中 / 2=高）。 */
  val priority: Int,
  /** 行きたいに入れた日時（wishlist.createdAt）。 */
  val wishedAt: Date,
  /**
   * 行った日時。立ち寄りで終わったならその到着時刻、記録なしで終えたなら選んだ日。
   * 記録なしで行った日が分からないときは null（ずっと前に行った場所のため → adr/0064）。
   */
  val fulfilledAt: Date?,
  /** どこから生まれたか（[WishFulfillmentSource] の名前）。 */
  val source: String = WishFulfillmentSource.STOP.name,
  /**
   * 終わらせた立ち寄り（[WishFulfillmentSource.STOP] の行）。記録なしで行った行は null。
   * 立ち寄りを消すと null になる（SET NULL）ので、STOP なのに null なら「終わらせた立ち寄りが消えた」。
   */
  val stopId: Long? = null,
)
