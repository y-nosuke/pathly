package com.pathly.presentation.history

import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.track.Photo
import com.pathly.domain.track.PhotoPlace
import com.pathly.domain.usecase.TrackEdit
import com.pathly.presentation.history.photos.PhotoInsertion
import com.pathly.presentation.history.photos.PhotoItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/**
 * 経路詳細の写真: 保存済みの写真と、画面に出す形（→ docs/specs/photos.md）。足す・外す・指定は経路の下書きに溜める。
 *
 * @param shown 下書きを当てた写真。保存済みの写真を読むまでは null。
 * @param dispatcher 画像のパスを引くスレッド（メインの外）。
 */
internal class TrackDetailPhotoList(
  shown: Flow<List<Photo>?>,
  private val store: PhotoStore,
  private val scope: CoroutineScope,
  dispatcher: CoroutineDispatcher,
) {
  private val _saved = MutableStateFlow<List<Photo>?>(null)

  /** 保存済みの写真（下書きを当てる相手）。読むまでは null。 */
  val saved: StateFlow<List<Photo>?> = _saved.asStateFlow()

  /** 画面に出す写真。読むまでは null（「写真が 1 枚もない」と区別する）。 */
  val items: StateFlow<List<PhotoItem>?> = combine(shown, _saved) { list, saved -> list to saved }
    // 保存した直後は出す写真が同じでも、画像が一時置き場から移るので、保存済みが変わったらパスを引き直す。
    .distinctUntilChanged()
    .map { (list, _) -> list?.map { PhotoItem(it.id, it.stopId, it.takenAt, store.imagePath(it.id), it.original, it.contentHash, it.area, it.position, it.beforePhotoId) } }
    .flowOn(dispatcher)
    .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

  private var job: Job? = null

  fun observe(trackId: Uuid) {
    job?.cancel()
    _saved.value = null
    job = scope.launch { store.observeOfTrack(trackId).collect { _saved.value = it } }
  }

  /** 保存した直後の姿を読み直す（DB の変化が流れてくるのを待たない）。 */
  suspend fun reload(trackId: Uuid) {
    _saved.value = store.observeOfTrack(trackId).first()
  }
}

/** 経路詳細の写真への操作。どれも経路の下書きに溜める（[edit]）。 */
internal class TrackPhotoActions(private val edit: (TrackEdit) -> Unit) {
  /** 一時置き場に作った写真を下書きに足す。[movedIds] は立ち寄りの行から選んだ追加済みの写真。 */
  fun add(added: List<Photo>, movedIds: List<Uuid>, stopId: Uuid?) {
    if (added.isEmpty() && movedIds.isEmpty()) return
    edit(TrackEdit.AddPhotos(added, movedIds.toSet(), stopId))
  }

  fun remove(photoId: Uuid) = edit(TrackEdit.RemovePhoto(photoId))

  fun setStop(photoId: Uuid, stopId: Uuid?) = edit(TrackEdit.SetPhotoStop(photoId, stopId))

  fun move(photoIds: List<Uuid>, place: PhotoPlace?) = edit(TrackEdit.MovePhotos(photoIds, place))

  /** ドラッグで置いた所へ差し込む。 */
  fun insert(photoIds: List<Uuid>, place: PhotoPlace?, insertion: PhotoInsertion) = edit(TrackEdit.MovePhotos(photoIds, place, insertion.beforePhotoId, insertion.order))
}
