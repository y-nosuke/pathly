package com.pathly.presentation.history.photos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.gateway.OriginalImages
import com.pathly.domain.gateway.PhotoAccess
import com.pathly.domain.gateway.PhotoGallery
import com.pathly.domain.settings.AppSettings
import com.pathly.domain.track.Photo
import com.pathly.domain.usecase.AddPhotosResult
import com.pathly.domain.usecase.AddPhotosUseCase
import com.pathly.domain.usecase.PickPhotosUseCase
import com.pathly.presentation.common.failureMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import kotlin.uuid.Uuid

/**
 * 経路詳細の写真の候補と追加（→ docs/specs/photos.md）。追加した写真は経路の下書きに載せるので、経路に入るのは［保存］を押したとき。
 */
@HiltViewModel
class TrackPhotosViewModel @Inject constructor(
  private val gallery: PhotoGallery,
  private val addPhotos: AddPhotosUseCase,
  private val pickPhotos: PickPhotosUseCase,
  private val originalImages: OriginalImages,
  private val settings: AppSettings,
) : ViewModel() {

  /** 地図に写真の印を出すか。 */
  val showOnMap: StateFlow<Boolean> = settings.showPhotosOnMap

  fun toggleShowOnMap() {
    settings.setShowPhotosOnMap(!showOnMap.value)
  }

  /** 拡大表示の原本の状態（中身のハッシュごと）。 */
  private val _originals = MutableStateFlow<Map<String, OriginalImage>>(emptyMap())
  val originals: StateFlow<Map<String, OriginalImage>> = _originals.asStateFlow()

  /**
   * 拡大表示に出した写真の原本を用意する。端末に無ければ、Wi-Fi のときか本人が押した（[requested]）ときに取ってくる。
   */
  fun showOriginal(contentHash: String, requested: Boolean) {
    if (_originals.value[contentHash] == OriginalImage.Loading) return
    viewModelScope.launch {
      val local = originalImages.localPath(contentHash)
      if (local != null) return@launch setOriginal(contentHash, OriginalImage.Ready(local))
      if (!requested && !originalImages.isUnmetered()) return@launch setOriginal(contentHash, OriginalImage.NotFetched)
      if (_originals.value[contentHash] == OriginalImage.Loading) return@launch
      setOriginal(contentHash, OriginalImage.Loading)
      val fetched = originalImages.fetch(contentHash)
      setOriginal(contentHash, fetched?.let(OriginalImage::Ready) ?: OriginalImage.Failed)
    }
  }

  private fun setOriginal(contentHash: String, image: OriginalImage) {
    _originals.update { it + (contentHash to image) }
  }

  private val _candidates = MutableStateFlow(PhotoCandidates(loaded = false))
  val candidates: StateFlow<PhotoCandidates> = _candidates.asStateFlow()

  private val _picked = MutableStateFlow(PickedPhotos())
  val picked: StateFlow<PickedPhotos> = _picked.asStateFlow()

  /** 選んだ写真を読んでいる・追加している間は true（次の操作を受け付けない）。 */
  private val _adding = MutableStateFlow(false)
  val adding: StateFlow<Boolean> = _adding.asStateFlow()

  private val _message = MutableStateFlow<String?>(null)
  val message: StateFlow<String?> = _message.asStateFlow()

  private var candidatesRange: Pair<Instant, Instant>? = null

  /** 権限と候補を読み直す（開いたとき・画面に戻ったとき・権限を聞いた後）。 */
  fun refreshCandidates(from: Instant, to: Instant) {
    // 別の経路の候補は出さない。
    if (from to to != candidatesRange) {
      candidatesRange = from to to
      _candidates.value = PhotoCandidates(loaded = false)
    }
    viewModelScope.launch {
      val found = gallery.takenBetween(from, to)
      val duplicates = pickPhotos.duplicates(found, _picked.value.photos)
      _picked.update { it.copy(duplicates = duplicates) }
      _candidates.value = PhotoCandidates(gallery.access(), found)
    }
  }

  /** 写真選択ツールで選んだものを、追加の一覧に並べる。 */
  fun pick(uris: List<String>) {
    if (uris.isEmpty() || _adding.value) return
    _adding.value = true
    viewModelScope.launch {
      try {
        val result = pickPhotos(uris, _candidates.value.photos + _picked.value.photos)
        _picked.update { it.copy(photos = it.photos + result.photos, toCheck = result.checked) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _message.value = failureMessage("写真を読み込めませんでした", e)
      } finally {
        _adding.value = false
      }
    }
  }

  /** [PickedPhotos.toCheck] のチェックを画面が付けた。 */
  fun onPickedChecked() {
    _picked.update { it.copy(toCheck = emptyList()) }
  }

  /** 追加の一覧を閉じた（選んだ写真は持ち越さない）。 */
  fun clearPicked() {
    _picked.value = PickedPhotos()
  }

  /**
   * 選んだ写真の縮小版を作り、できたものを [onStaged] で下書きに渡す。[current] は下書きを当てた経路の写真。
   */
  fun add(
    trackId: Uuid,
    selected: List<GalleryPhoto>,
    stopId: Uuid?,
    current: List<Photo>,
    onStaged: (added: List<Photo>, movedIds: List<Uuid>, stopId: Uuid?) -> Unit,
  ) {
    if (selected.isEmpty()) return
    if (_adding.value) return
    _adding.value = true
    viewModelScope.launch {
      try {
        val result = addPhotos(trackId, selected, stopId, current)
        onStaged(result.added, result.alreadyAdded, stopId)
        _message.value = addedMessage(result, stopId)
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
    if (result.failed > 0) "${result.failed}件は追加できませんでした（読み込めないか、空き容量がありません）" else null,
  ).joinToString("。").ifEmpty {
    // 足した写真は一覧に出るので、知らせない。立ち寄りの行から追加済みの写真を選んだときは、そこへ移る。
    if (result.added.isEmpty() && stopId == null) "追加済みの写真です" else null
  }

  fun clearMessage() {
    _message.update { null }
  }
}

/** 拡大表示の原本 1 枚の状態。 */
sealed interface OriginalImage {
  /** 端末に無く、まだ取っていない（Wi-Fi でないので、押すまで待つ）。 */
  data object NotFetched : OriginalImage

  data object Loading : OriginalImage

  data object Failed : OriginalImage

  data class Ready(val path: String) : OriginalImage
}

/** 追加の一覧に出す候補と、写真を読める範囲。 */
data class PhotoCandidates(
  val access: PhotoAccess = PhotoAccess.NONE,
  val photos: List<GalleryPhoto> = emptyList(),
  val loaded: Boolean = true,
)

/**
 * 追加の一覧に、写真選択ツールから足した写真。[toCheck] は画面がこれからチェックを付ける URI。
 * [duplicates] は [photos] と同じ写真の候補の URI（候補の側は出さない）。
 */
data class PickedPhotos(
  val photos: List<GalleryPhoto> = emptyList(),
  val toCheck: List<String> = emptyList(),
  val duplicates: Set<String> = emptySet(),
)
