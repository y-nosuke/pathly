package com.pathly.domain.usecase

import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.place.PlaceAllocation
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.query.PlaceStopsQueries
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.track.Track
import com.pathly.domain.track.TrackRepository
import com.pathly.util.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 経路を直す手順（名前・お気に入り・消す・経路詳細で溜めた編集の保存）。どれも Unit of Work の中で経路の集約を読む → メソッドを呼ぶ →
 * 保存する（消す）。
 */
@Singleton
class TrackEditUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val tracks: TrackRepository,
  private val places: PlaceRepository,
  private val allocation: PlaceAllocation,
  private val placeStops: PlaceStopsQueries,
  private val clock: Clock,
  private val facilities: PickedFacilityResolver,
  private val photos: PhotoStore,
) {

  private val logger = Logger("TrackEditUseCase")

  /** 経路名を変える（空白だけなら未命名に戻す）。 */
  suspend fun rename(trackId: Uuid, name: String?) {
    edit(trackId) { it.rename(name, clock.instant()) }
    logger.i("Renamed track $trackId")
  }

  /** お気に入りを付け外しする。 */
  suspend fun setFavorite(trackId: Uuid, favorite: Boolean) {
    edit(trackId) { it.changeFavorite(favorite, clock.instant()) }
    logger.i("Set favorite=$favorite for track $trackId")
  }

  /**
   * 経路詳細で溜めた編集 [edits] を、最新の経路に順に当てて 1 回の書き込みで保存する（→ adr/0081・adr/0066）。
   * 途中で失敗したら（書けない）どれも入らず、例外を投げる（画面は変更を残して「保存できませんでした」を出す）。
   * 記録中に検出で足された立ち寄りは、どの編集も指していないのでそのまま残る。対象の立ち寄り・選んだ場所がもう無い編集は飛ばす。
   * 途中の編集で作ったのに最後にどの立ち寄りも使っていない場所は、同じ書き込みで消す。立ち寄りの行から直した場所の名前・行きたいも
   * 同じ書き込みで入れる（場所は触った項目だけを直す → [AllocatingTrackEditPlaces.finish]）。
   *
   * 経路が無ければ例外（ほかで消された）。
   */
  suspend fun saveEdits(trackId: Uuid, edits: List<TrackEdit>) {
    if (edits.isEmpty()) return
    val resolved = facilities.resolveFacilities(edits)
    var removedPhotos = emptyList<Uuid>()
    // 保存が失敗すると行は戻るが画像は戻らないので、写した画像を控えて消す。
    val inserted = mutableListOf<Uuid>()
    var committed = false
    try {
      unitOfWork.run {
        val track = checkNotNull(load(tracks, TrackId(trackId))) { "経路 $trackId が無い" }
        val now = clock.instant()
        val placeOf = AllocatingTrackEditPlaces(this, allocation, places, resolved)
        edits.forEach { it.applyTo(track, now, placeOf) }
        save(tracks, track)
        placeOf.finish(track, now, placeStops)
        // まとめた立ち寄りの写真は、この後に走るポリシーが残る立ち寄りへ指し直す。
        removedPhotos = savePhotos(trackId, edits, inserted)
      }
      committed = true
    } finally {
      if (!committed) withContext(NonCancellable) { photos.deleteImages(inserted) }
    }
    withContext(NonCancellable) { photos.deleteImages(removedPhotos) }
    if (inserted.isNotEmpty()) photos.requestUpload()
    logger.i("Saved ${edits.size} edits for track $trackId")
  }

  /** 写真の操作を今の写真に当て、違う分だけを書く。足す写真は [inserted] に控え、外した写真の id を返す（画像は書き込みが確定してから消す）。 */
  private suspend fun savePhotos(trackId: Uuid, edits: List<TrackEdit>, inserted: MutableList<Uuid>): List<Uuid> {
    val saved = photos.ofTrack(trackId)
    val after = saved.applyPhotoEdits(edits)
    if (after == saved) return emptyList()
    val afterById = after.associateBy { it.id }
    val removed = saved.map { it.id }.filterNot { it in afterById }
    // 外してから同じ写真を足し直せるように、先に消す。
    photos.delete(removed)
    val savedIds = saved.mapTo(HashSet()) { it.id }
    val added = after.filterNot { it.id in savedIds }
    inserted += added.map { it.id }
    photos.insert(added)
    saved.mapNotNull { old -> afterById[old.id]?.takeIf { it.stopId != old.stopId } }
      .groupBy { it.stopId }
      .forEach { (stopId, moved) -> photos.setStop(moved.map { it.id }, stopId) }
    return removed
  }

  /**
   * 経路を消す（立ち寄り・点も一緒に消える）。`TrackDeleted` を受けたポリシーが、同じトランザクションで、その経路の立ち寄りで終わった行きたいを戻し、
   * 結び付いていた計画から結び付きを外して状態を求め直す。
   *
   * 写真の情報は経路と一緒に消える。画像はファイルなので、消えた後に消す（途中で失敗したら画像が残るだけにする）。
   */
  suspend fun delete(trackId: Uuid) {
    // 消した後は行が無いので、画像の id は同じトランザクションの中で控える。
    var photoIds = emptyList<Uuid>()
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      photoIds = photos.idsOfTrack(trackId)
      track.delete()
      delete(tracks, track)
    }
    withContext(NonCancellable) { photos.deleteImages(photoIds) }
    logger.i("Deleted track $trackId")
  }

  private suspend fun edit(trackId: Uuid, change: (Track) -> Unit) {
    unitOfWork.run {
      val track = load(tracks, TrackId(trackId)) ?: return@run
      change(track)
      save(tracks, track)
    }
  }
}
