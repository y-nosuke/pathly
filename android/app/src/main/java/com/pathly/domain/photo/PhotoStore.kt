package com.pathly.domain.photo

import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

/**
 * 経路の写真の置き場（情報と縮小版の画像 → docs/specs/photos.md）。集約ではないので、Unit of Work を通さずに書く。
 */
interface PhotoStore {

  /** 経路の写真（撮影時刻の順）。 */
  fun observeOfTrack(trackId: Uuid): Flow<List<Photo>>

  /** 経路の写真（撮影時刻の順）。保存の書き込みの中で読む。 */
  suspend fun ofTrack(trackId: Uuid): List<Photo>

  /**
   * [sources] の縮小版を一時置き場に作る（情報は書かない → [insert]）。[current]（下書きを当てた経路の写真）にある写真は作らず、
   * 立ち寄りを指定して渡したものは [StagedPhotos.alreadyAdded] に入れる。
   */
  suspend fun stage(trackId: Uuid, sources: List<PhotoSource>, current: List<Photo>): StagedPhotos

  /** [stage] した写真を足す（画像を本来の置き場へ写し、情報を書く）。経路が無い・同じ写真がある分は足さない。 */
  suspend fun insert(photos: List<Photo>)

  /** [uri] の写真の中身のハッシュ（[Photo.contentHash] と同じ）。読めなければ null。 */
  suspend fun contentHash(uri: String): String?

  /** 送るのを待っている原本の枚数。 */
  fun observePendingOriginalCount(): Flow<Int>

  /** 待っている原本の送信を予約する。写真を足す書き込みが確定してから呼ぶ。 */
  fun requestUpload()

  /** 一時置き場の画像を消す（保存した・捨てた下書きの後始末）。 */
  fun discardDrafts(ids: Collection<Uuid>)

  /** [stopIds] の立ち寄りを指定してある写真。 */
  suspend fun ofStops(stopIds: Collection<Uuid>): List<Photo>

  /** 写真の立ち寄りの指定を変える（null で指定なし）。 */
  suspend fun setStop(ids: List<Uuid>, stopId: Uuid?)

  /** 写真の情報だけを消す（画像は、書き込みが確定してから [deleteImages] で消す。端末のギャラリーの原本は触らない）。 */
  suspend fun delete(ids: List<Uuid>)

  /** 経路の写真の id。経路を消す前に控えて、消した後に [deleteImages] へ渡す。 */
  suspend fun idsOfTrack(trackId: Uuid): List<Uuid>

  /** 画像だけを消す（情報の行はもう無い）。 */
  suspend fun deleteImages(ids: List<Uuid>)

  /** 縮小版の画像のパス（一時置き場のものも返す）。画像が無ければ null（書き出しには画像が入らないため、情報だけのことがある）。 */
  fun imagePath(id: Uuid): String?
}
