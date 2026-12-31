package com.pathly.presentation.history.photos

import com.pathly.domain.gateway.GalleryPhoto
import com.pathly.domain.track.PhotoPlace
import kotlin.uuid.Uuid

/** 経路詳細の画面に渡す、写真の表示と操作（→ docs/specs/photos.md）。 */
data class TrackPhotosUi(
  val photos: List<PhotoItem> = emptyList(),
  /** [photos] と [candidates] を読み終えたか。読むまでは、帯を出さない。 */
  val loaded: Boolean = true,
  val candidates: PhotoCandidates = PhotoCandidates(),
  val picked: PickedPhotos = PickedPhotos(),
  val adding: Boolean = false,
  val message: String? = null,
  val onMessageShown: () -> Unit = {},
  val onRefresh: () -> Unit = {},
  val onPick: (uris: List<String>) -> Unit = {},
  val onPickedChecked: () -> Unit = {},
  val onAddClosed: () -> Unit = {},
  val onAdd: (selected: List<GalleryPhoto>, stopId: Uuid?) -> Unit = { _, _ -> },
  val onSetStop: (photoId: Uuid, stopId: Uuid?) -> Unit = { _, _ -> },
  val onInsert: (photoIds: List<Uuid>, place: PhotoPlace?, insertion: PhotoInsertion) -> Unit = { _, _, _ -> },
  val onRemove: (Uuid) -> Unit = {},
  val originals: Map<String, OriginalImage> = emptyMap(),
  val onShowOriginal: (contentHash: String, requested: Boolean) -> Unit = { _, _ -> },
  /** 地図に写真の印を出すか（レイヤーで切り替える）。 */
  val showOnMap: Boolean = true,
  val onToggleShowOnMap: () -> Unit = {},
)

/** 追加の一覧を開いている状態。[stopId] は立ち寄りの行から開いたときの指定。 */
internal data class PhotoAddRequest(val stopId: Uuid?)
