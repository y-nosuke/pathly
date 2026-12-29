package com.pathly.presentation.history.photos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.di.ComputeDispatcher
import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.photo.PhotoStore
import com.pathly.domain.usecase.AddPhotosResult
import com.pathly.domain.usecase.AddPhotosUseCase
import com.pathly.presentation.common.failureMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import kotlin.uuid.Uuid

/** 経路詳細の写真（→ docs/specs/photos.md）。追加と外すは、経路の［保存］を待たずにすぐ入る。 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TrackPhotosViewModel @Inject constructor(
  private val gallery: PhotoGallery,
  private val store: PhotoStore,
  private val addPhotos: AddPhotosUseCase,
  private val removalQueue: PhotoRemovalQueue,
  @ComputeDispatcher dispatcher: CoroutineDispatcher,
) : ViewModel() {

  private val trackId = MutableStateFlow<Uuid?>(null)

  /** 経路の写真（撮影日時の順。外すのを待っている写真は除く）。 */
  val photos: StateFlow<List<PhotoItem>> = combine(
    trackId.filterNotNull().flatMapLatest { store.observeOfTrack(it) },
    removalQueue.hiddenIds,
  ) { photos, hidden ->
    photos.filterNot { it.id in hidden }.map { PhotoItem(it.id, it.stopId, it.takenAt, store.imagePath(it.id)) }
  }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  private val _candidates = MutableStateFlow(PhotoCandidates())
  val candidates: StateFlow<PhotoCandidates> = _candidates.asStateFlow()

  /** 追加している間は true（次の追加を受け付けない）。 */
  private val _adding = MutableStateFlow(false)
  val adding: StateFlow<Boolean> = _adding.asStateFlow()

  /** 外すのを待っている写真（「取り消す」を出す）。 */
  val pendingRemoval: StateFlow<Uuid?> = removalQueue.pending

  private val _message = MutableStateFlow<String?>(null)
  val message: StateFlow<String?> = _message.asStateFlow()

  fun load(id: Uuid) {
    trackId.value = id
  }

  /** 権限と候補を読み直す（開いたとき・画面に戻ったとき・権限を聞いた後）。 */
  fun refreshCandidates(from: Instant, to: Instant) {
    viewModelScope.launch {
      _candidates.value = PhotoCandidates(gallery.access(), gallery.takenBetween(from, to))
    }
  }

  fun add(selected: List<GalleryPhoto>, pickedUris: List<String>, stopId: Uuid?) {
    val id = trackId.value ?: return
    if (selected.isEmpty() && pickedUris.isEmpty()) return
    if (_adding.value) return
    _adding.value = true
    viewModelScope.launch {
      try {
        removalQueue.commitNow()
        _message.value = addedMessage(addPhotos(id, selected, pickedUris, stopId), stopId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _message.value = failureMessage("写真を追加できませんでした", e)
      } finally {
        _adding.value = false
      }
    }
  }

  private fun addedMessage(result: AddPhotosResult, stopId: Uuid?): String? = listOfNotNull(
    if (result.added > 0) "${result.added}件の写真を追加しました" else null,
    if (result.failed > 0) "${result.failed}件は追加できませんでした（読み込めないか、空き容量がありません）" else null,
    if (result.unknownTime > 0) "撮影日時の分からない写真 ${result.unknownTime}件は追加できませんでした" else null,
  ).joinToString("。").ifEmpty {
    // 立ち寄りの行から追加済みの写真を選んだときは、指定が付いて写真がそこへ移る（見れば分かる）。
    if (stopId == null) "追加済みの写真です" else null
  }

  fun setStop(id: Uuid, stopId: Uuid?) {
    viewModelScope.launch {
      try {
        store.setStop(listOf(id), stopId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _message.value = failureMessage("立ち寄りを変えられませんでした", e)
      }
    }
  }

  fun remove(id: Uuid) = removalQueue.request(id)

  fun undoRemove() = removalQueue.undo()

  fun commitRemove() = removalQueue.commit()

  fun clearMessage() {
    _message.update { null }
  }

  override fun onCleared() {
    removalQueue.commit()
  }
}

/** 追加の一覧に出す候補と、写真を読める範囲。 */
data class PhotoCandidates(
  val access: PhotoAccess = PhotoAccess.NONE,
  val photos: List<GalleryPhoto> = emptyList(),
)
