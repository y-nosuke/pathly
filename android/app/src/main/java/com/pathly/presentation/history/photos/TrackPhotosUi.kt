package com.pathly.presentation.history.photos

import com.pathly.domain.gateway.GalleryPhoto
import kotlin.uuid.Uuid

/** 経路詳細の画面に渡す、写真の表示と操作（→ docs/specs/photos.md）。 */
data class TrackPhotosUi(
  val photos: List<PhotoItem> = emptyList(),
  val candidates: PhotoCandidates = PhotoCandidates(),
  val adding: Boolean = false,
  /** 外すのを待っている写真。 */
  val pendingRemoval: Uuid? = null,
  val message: String? = null,
  val onMessageShown: () -> Unit = {},
  val onRefresh: () -> Unit = {},
  val onAdd: (selected: List<GalleryPhoto>, pickedUris: List<String>, stopId: Uuid?) -> Unit = { _, _, _ -> },
  val onSetStop: (photoId: Uuid, stopId: Uuid?) -> Unit = { _, _ -> },
  val onRemove: (Uuid) -> Unit = {},
  val onUndoRemove: () -> Unit = {},
  val onCommitRemove: () -> Unit = {},
)

/** 追加の一覧を開いている状態。[stopId] は立ち寄りの行から開いたときの指定。 */
internal data class PhotoAddRequest(val stopId: Uuid?)
