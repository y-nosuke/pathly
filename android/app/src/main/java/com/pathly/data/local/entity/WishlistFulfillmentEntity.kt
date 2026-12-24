package com.pathly.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pathly.domain.place.WishFulfillmentSource
import com.pathly.domain.shared.newUuid
import java.util.Date
import kotlin.uuid.Uuid

/**
 * 行きたいの履歴。行きたいに入れて、実際に行った 1 回ぶん。入れた後に立ち寄りが記録されたときのほか、
 * 場所の編集の「行った」で、その場所の立ち寄りを選んで（→ adr/0082）、または記録なしで（→ adr/0064）終えたときにも足す。
 *
 * 行ったら wishlist の行を消してここへ移す。1 place に何行あってもよく、件数が「行きたいで行った回数」になる。
 * 立ち寄りで終わった行・選んだ立ち寄りで終わった行は、その立ち寄りを指す（[stopId]）。その立ち寄りが消えた・ほかの場所へ移った
 * （立ち寄りで終わった行は、到着が入れた日時より前になったときも）ら、行を消して行きたいに戻す（→ adr/0065・adr/0082）。
 * 立ち寄りをまとめたら、残る立ち寄りを指し直す。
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
      // 立ち寄りを消しても DB は書き換えない。行きたいの見直しのポリシーが同じトランザクションで直し、
      // コミットのときに指す立ち寄りがあるかを確かめる（→ adr/0070）。
      onDelete = ForeignKey.NO_ACTION,
      deferred = true,
    ),
  ],
  indices = [Index(value = ["placeId"]), Index(value = ["stopId"])],
)
data class WishlistFulfillmentEntity(
  @PrimaryKey
  val id: Uuid = newUuid(),
  val placeId: Uuid,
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
   * 終わらせた立ち寄り（[WishFulfillmentSource.STOP]・[WishFulfillmentSource.CHOSEN_STOP] の行）。記録なしで行った行は null。
   * v27 より前に立ち寄りを消して null になった STOP の行は「終わらせた立ち寄りが消えた」（行きたいの見直しで消える）。
   */
  val stopId: Uuid? = null,
)
