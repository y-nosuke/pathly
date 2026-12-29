package com.pathly.domain.photo

import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

/**
 * 経路の写真の置き場（情報と縮小版の画像 → docs/specs/photos.md）。集約ではないので、Unit of Work を通さずに書く。
 */
interface PhotoStore {

  /** 経路の写真（撮影時刻の順）。 */
  fun observeOfTrack(trackId: Uuid): Flow<List<Photo>>

  /**
   * [sources] の縮小版を作って経路に足し、足せた枚数と失敗した枚数を返す。読めない写真・追加済みの写真は足さない（立ち寄りを指定して渡したら、指定だけを付ける）。経路が無ければ何も足さない。
   */
  suspend fun add(trackId: Uuid, sources: List<PhotoSource>): PhotoAddCount

  /** [stopIds] の立ち寄りを指定してある写真。 */
  suspend fun ofStops(stopIds: Collection<Uuid>): List<Photo>

  /** 写真の立ち寄りの指定を変える（null で指定なし）。 */
  suspend fun setStop(ids: List<Uuid>, stopId: Uuid?)

  /** 写真を外す（情報と画像を消す。端末のギャラリーの原本は触らない）。 */
  suspend fun remove(ids: List<Uuid>)

  /** 経路の写真の id。経路を消す前に控えて、消した後に [deleteImages] へ渡す。 */
  suspend fun idsOfTrack(trackId: Uuid): List<Uuid>

  /** 画像だけを消す（情報の行は経路と一緒に消えている）。 */
  suspend fun deleteImages(ids: List<Uuid>)

  /** 縮小版の画像のパス。画像が無ければ null（書き出しには画像が入らないため、情報だけのことがある）。 */
  fun imagePath(id: Uuid): String?
}
